package com.rmsftc.utils.logger;

import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * A static log-event bus: code anywhere calls {@link #log(String, String)}
 * (or a level method like {@link #warn(String, String)}) with a caption
 * and details, and every attached {@link LogSystem} receives the event
 * with its {@link LogType}, level, and a timestamp. When nothing is
 * attached, logging is a no-op, so hot paths (e.g. behavior-tree ticks)
 * can log unconditionally; use the lazy {@link Supplier} forms, or guard
 * with {@link #isEnabled(LogLevel)}, when building the message is not
 * free.
 *
 * <p>Two filters decide whether an event is delivered:
 * <ul>
 *   <li><b>Level:</b> {@link #setMinimumLevel(LogLevel)} drops events
 *       below the minimum (default {@link LogLevel#DEBUG}: keep
 *       everything).</li>
 *   <li><b>Type:</b> each event carries a {@link LogType} — untagged
 *       calls are {@link LogType#UTILITY}. Only enabled types are
 *       delivered, and by default only {@code UTILITY} is enabled, so
 *       verbose subsystems that tag their logs with their own type stay
 *       off the driver station until {@link #enableType(LogType)} opts
 *       them in. The exception: {@link LogLevel#WARN} and
 *       {@link LogLevel#ERROR} events are always delivered (subject to
 *       the minimum level), whatever their type — filtering exists to
 *       prevent telemetry clutter, not to hide problems.</li>
 * </ul>
 *
 * <p>The ftc module's {@code LogSinks} provides ready-made telemetry,
 * logcat, and file sinks; {@link FileLogSystem} is the file sink itself.
 * For plain stdout:
 * <pre>
 * Logger.attachSink((caption, data) -&gt; System.out.println(caption + ": " + data));
 * </pre>
 *
 * <p>Logging never throws into the caller because a sink (or a lazy
 * message supplier) failed: the failure is counted in
 * {@link #getSinkFailureCount()} and the remaining sinks still receive
 * the event. Null arguments are the exception — they are programming
 * errors and throw {@link NullPointerException} immediately, whether or
 * not anyone is listening.
 *
 * <p>Generic equivalent of BehaviorArchitectures' {@code util} Logger,
 * kept API-compatible (minus that library's own caption constants, which
 * stay with it) so that library can swap its {@code util} module for
 * this one later.
 */
public class Logger {
    private static final Set<LogSystem> loggers = new CopyOnWriteArraySet<>();
    private static volatile LogLevel minimumLevel = LogLevel.DEBUG;
    private static final AtomicLong sinkFailures = new AtomicLong();

    // Type filter state. Guarded by typeLock; read on every log call,
    // so isTypeEnabled takes the lock only for the set lookups.
    private static final Object typeLock = new Object();
    private static final Set<LogType> enabledTypes = new HashSet<>();
    private static final Set<LogType> disabledTypes = new HashSet<>();
    private static boolean allTypesEnabled;

    static {
        enabledTypes.add(LogType.UTILITY);
    }

    public Logger() {}

    /**
     * A level-aware sink: the shape {@link #attachSink(LevelSink)}
     * adapts. Use it when the sink cares about severity (telemetry,
     * logcat); use the {@link BiConsumer} form when it does not.
     */
    @FunctionalInterface
    public interface LevelSink {
        void log(LogLevel level, String caption, String data);
    }

    /**
     * A type- and level-aware sink: the shape
     * {@link #attachSink(TypedSink)} adapts, for sinks that render or
     * route by {@link LogType} as well as severity.
     */
    @FunctionalInterface
    public interface TypedSink {
        void log(LogType type, LogLevel level, String caption, String data);
    }

    /**
     * Detaches every sink and restores the defaults: minimum level
     * {@link LogLevel#DEBUG}, only {@link LogType#UTILITY} enabled.
     */
    public static void reset() {
        loggers.clear();
        minimumLevel = LogLevel.DEBUG;
        sinkFailures.set(0);
        synchronized (typeLock) {
            enabledTypes.clear();
            enabledTypes.add(LogType.UTILITY);
            disabledTypes.clear();
            allTypesEnabled = false;
        }
    }

    public static void attachLogger(LogSystem... loggers) {
        Objects.requireNonNull(loggers, "loggers");
        for (LogSystem logger : loggers) {
            attachLogger(logger);
        }
    }

    public static void attachLogger(LogSystem logger) {
        loggers.add(Objects.requireNonNull(logger, "logger"));
    }

    public static void removeLogger(LogSystem logSystem) {
        loggers.remove(Objects.requireNonNull(logSystem, "logSystem"));
    }

    /** Events below this level are dropped. Default: everything. */
    public static void setMinimumLevel(LogLevel level) {
        minimumLevel = Objects.requireNonNull(level, "level");
    }

    public static LogLevel getMinimumLevel() {
        return minimumLevel;
    }

    // ------------------------- Type filtering -------------------------

    /**
     * Opts {@code type} in: its {@link LogLevel#DEBUG} and
     * {@link LogLevel#INFO} events start reaching the sinks (its WARN
     * and ERROR events always did). This is how a verbose subsystem's
     * logs get onto the driver station when debugging it.
     */
    public static void enableType(LogType type) {
        Objects.requireNonNull(type, "type");
        synchronized (typeLock) {
            disabledTypes.remove(type);
            enabledTypes.add(type);
        }
    }

    /**
     * Opts {@code type} out: its DEBUG/INFO events stop reaching the
     * sinks. WARN/ERROR still pass — use
     * {@link #setMinimumLevel(LogLevel)} to cut those.
     */
    public static void disableType(LogType type) {
        Objects.requireNonNull(type, "type");
        synchronized (typeLock) {
            enabledTypes.remove(type);
            disabledTypes.add(type);
        }
    }

    /** {@link #enableType(LogType)} or {@link #disableType(LogType)}. */
    public static void setTypeEnabled(LogType type, boolean enabled) {
        if (enabled) {
            enableType(type);
        } else {
            disableType(type);
        }
    }

    /**
     * Replaces the enabled set with exactly {@code types} (an
     * allowlist): every other type's DEBUG/INFO events are dropped.
     * {@code setEnabledTypes()} with no arguments silences all
     * DEBUG/INFO; WARN/ERROR still pass.
     */
    public static void setEnabledTypes(LogType... types) {
        Objects.requireNonNull(types, "types");
        synchronized (typeLock) {
            enabledTypes.clear();
            disabledTypes.clear();
            allTypesEnabled = false;
            for (LogType type : types) {
                enabledTypes.add(Objects.requireNonNull(type, "type"));
            }
        }
    }

    /**
     * Enables every type, including ones not yet seen. A later
     * {@link #disableType(LogType)} still opts that one type back out.
     */
    public static void enableAllTypes() {
        synchronized (typeLock) {
            allTypesEnabled = true;
            disabledTypes.clear();
        }
    }

    /** True when {@code type}'s DEBUG/INFO events reach the sinks. */
    public static boolean isTypeEnabled(LogType type) {
        Objects.requireNonNull(type, "type");
        synchronized (typeLock) {
            if (disabledTypes.contains(type)) return false;
            return allTypesEnabled || enabledTypes.contains(type);
        }
    }

    /**
     * The explicitly enabled types (a copy). Empty with
     * {@link #enableAllTypes()} in effect does not mean nothing is
     * enabled — check {@link #isTypeEnabled(LogType)} for a given type.
     */
    public static Set<LogType> getEnabledTypes() {
        synchronized (typeLock) {
            return Collections.unmodifiableSet(new HashSet<>(enabledTypes));
        }
    }

    // --------------------------- Enabled? -----------------------------

    /**
     * True when an untagged ({@link LogType#UTILITY}) event at
     * {@code level} would reach at least one sink. Guard expensive
     * message building with this on hot paths.
     */
    public static boolean isEnabled(LogLevel level) {
        return isEnabled(LogType.UTILITY, level);
    }

    /**
     * True when an event of {@code type} at {@code level} would reach
     * at least one sink: something is attached, the level is not below
     * the minimum, and the type is enabled (or the level is WARN/ERROR,
     * which always pass the type filter).
     */
    public static boolean isEnabled(LogType type, LogLevel level) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(level, "level");
        if (loggers.isEmpty() || level.ordinal() < minimumLevel.ordinal()) {
            return false;
        }
        return level.ordinal() >= LogLevel.WARN.ordinal() || isTypeEnabled(type);
    }

    /**
     * How many sink deliveries (or lazy message builds) have thrown
     * since the last {@link #reset()}. A nonzero count means some sink
     * is broken and events are being lost there — logging itself cannot
     * report that through the broken sink, so check this instead.
     */
    public static long getSinkFailureCount() {
        return sinkFailures.get();
    }

    // ----------------------------- Sinks ------------------------------

    /**
     * Adapts a plain (caption, message) consumer — the shape other
     * libraries' log hooks use — into an attached {@link LogSystem}.
     * The type and level are not passed to this form; see
     * {@link #attachSink(LevelSink)} and {@link #attachSink(TypedSink)}.
     * Returns the system so it can be removed later.
     */
    public static LogSystem attachSink(BiConsumer<String, String> sink) {
        Objects.requireNonNull(sink, "sink");
        LogSystem system = (caption, data, timeStampMs) -> sink.accept(caption, data);
        attachLogger(system);
        return system;
    }

    /**
     * Adapts a level-aware (level, caption, message) sink into an
     * attached {@link LogSystem}. Returns the system so it can be
     * removed later.
     */
    public static LogSystem attachSink(LevelSink sink) {
        Objects.requireNonNull(sink, "sink");
        LogSystem system = new LogSystem() {
            @Override
            public void log(String caption, String data, double timeStampMs) {
                sink.log(LogLevel.INFO, caption, data);
            }

            @Override
            public void log(LogLevel level, String caption, String data,
                            double timeStampMs) {
                sink.log(level, caption, data);
            }
        };
        attachLogger(system);
        return system;
    }

    /**
     * Adapts a type- and level-aware sink into an attached
     * {@link LogSystem}. Returns the system so it can be removed later.
     */
    public static LogSystem attachSink(TypedSink sink) {
        Objects.requireNonNull(sink, "sink");
        LogSystem system = new LogSystem() {
            @Override
            public void log(String caption, String data, double timeStampMs) {
                sink.log(LogType.UTILITY, LogLevel.INFO, caption, data);
            }

            @Override
            public void log(LogType type, LogLevel level, String caption,
                            String data, double timeStampMs) {
                sink.log(type, level, caption, data);
            }
        };
        attachLogger(system);
        return system;
    }

    // --------------------------- Log calls ----------------------------

    /** An untagged INFO event (type {@link LogType#UTILITY}). */
    public static void log(String caption, String data) {
        log(LogType.UTILITY, LogLevel.INFO, caption, data);
    }

    /** An untagged event at {@code level} (type {@link LogType#UTILITY}). */
    public static void log(LogLevel level, String caption, String data) {
        log(LogType.UTILITY, level, caption, data);
    }

    /** An event of {@code type} at {@code level}. */
    public static void log(LogType type, LogLevel level, String caption, String data) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(caption, "caption");
        Objects.requireNonNull(data, "data");
        // Nothing is listening (or the filters drop it): skip the
        // timestamp and the iteration. Every node tick logs, so this
        // is on the hot path.
        if (!isEnabled(type, level)) return;

        double timestampMs = System.currentTimeMillis();
        for (LogSystem logger : loggers) {
            try {
                logger.log(type, level, caption, data, timestampMs);
            } catch (RuntimeException ignored) {
                // One broken sink must not break the caller or other sinks.
                sinkFailures.incrementAndGet();
            }
        }
    }

    /** Lazy form: the message is only built if someone will receive it. */
    public static void log(LogLevel level, String caption, Supplier<String> data) {
        log(LogType.UTILITY, level, caption, data);
    }

    /** Lazy typed form: the message is only built if someone will receive it. */
    public static void log(LogType type, LogLevel level, String caption,
                           Supplier<String> data) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(caption, "caption");
        Objects.requireNonNull(data, "data");
        if (!isEnabled(type, level)) return;
        String message;
        try {
            message = data.get();
        } catch (RuntimeException ignored) {
            // A message builder that throws must not break the caller;
            // the event is dropped and counted like a sink failure.
            sinkFailures.incrementAndGet();
            return;
        }
        log(type, level, caption, Objects.requireNonNull(message, "data.get()"));
    }

    public static void debug(String caption, String data) {
        log(LogType.UTILITY, LogLevel.DEBUG, caption, data);
    }

    public static void debug(String caption, Supplier<String> data) {
        log(LogType.UTILITY, LogLevel.DEBUG, caption, data);
    }

    public static void debug(LogType type, String caption, String data) {
        log(type, LogLevel.DEBUG, caption, data);
    }

    public static void debug(LogType type, String caption, Supplier<String> data) {
        log(type, LogLevel.DEBUG, caption, data);
    }

    public static void info(String caption, String data) {
        log(LogType.UTILITY, LogLevel.INFO, caption, data);
    }

    public static void info(String caption, Supplier<String> data) {
        log(LogType.UTILITY, LogLevel.INFO, caption, data);
    }

    public static void info(LogType type, String caption, String data) {
        log(type, LogLevel.INFO, caption, data);
    }

    public static void info(LogType type, String caption, Supplier<String> data) {
        log(type, LogLevel.INFO, caption, data);
    }

    public static void warn(String caption, String data) {
        log(LogType.UTILITY, LogLevel.WARN, caption, data);
    }

    public static void warn(String caption, Supplier<String> data) {
        log(LogType.UTILITY, LogLevel.WARN, caption, data);
    }

    public static void warn(LogType type, String caption, String data) {
        log(type, LogLevel.WARN, caption, data);
    }

    public static void warn(LogType type, String caption, Supplier<String> data) {
        log(type, LogLevel.WARN, caption, data);
    }

    /** Warn, with the exception's type and message appended to the data. */
    public static void warn(String caption, String data, Throwable error) {
        log(LogType.UTILITY, LogLevel.WARN, caption, withError(data, error));
    }

    /** Typed warn, with the exception's type and message appended. */
    public static void warn(LogType type, String caption, String data, Throwable error) {
        log(type, LogLevel.WARN, caption, withError(data, error));
    }

    public static void error(String caption, String data) {
        log(LogType.UTILITY, LogLevel.ERROR, caption, data);
    }

    public static void error(String caption, Supplier<String> data) {
        log(LogType.UTILITY, LogLevel.ERROR, caption, data);
    }

    public static void error(LogType type, String caption, String data) {
        log(type, LogLevel.ERROR, caption, data);
    }

    public static void error(LogType type, String caption, Supplier<String> data) {
        log(type, LogLevel.ERROR, caption, data);
    }

    /** Error, with the exception's type and message appended to the data. */
    public static void error(String caption, String data, Throwable error) {
        log(LogType.UTILITY, LogLevel.ERROR, caption, withError(data, error));
    }

    /** Typed error, with the exception's type and message appended. */
    public static void error(LogType type, String caption, String data, Throwable error) {
        log(type, LogLevel.ERROR, caption, withError(data, error));
    }

    private static String withError(String data, Throwable error) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(error, "error");
        // Type + message, not a stack trace: telemetry sinks render one
        // line per caption, and the caller usually rethrows or handles
        // the exception itself, where the full trace belongs.
        return data + " [" + error.getClass().getSimpleName()
                + ": " + error.getMessage() + "]";
    }

}
