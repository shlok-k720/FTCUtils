package com.rmsftc.utils.logger;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;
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
 * <p>On top of the bus, all opt-in and quiet by default:
 * <ul>
 *   <li><b>Per-type minimum level</b> —
 *       {@link #setMinimumLevel(LogType, LogLevel)} raises the floor
 *       for one noisy type without touching the rest.</li>
 *   <li><b>Dedupe</b> — {@link #setDedupeEnabled(boolean)} collapses
 *       consecutive identical events into one line plus a
 *       "repeated N more times" summary.</li>
 *   <li><b>Throttle</b> — {@link #logEvery(String, long, String, String)}
 *       caps a call site to one event per interval.</li>
 *   <li><b>Ring buffer</b> — {@link #enableRingBuffer(int)} keeps the
 *       last ~500 events (pre-filter, so hidden DEBUG survives) for
 *       dump-on-error and crash reports; see {@link LogRingBuffer}
 *       and {@link CrashCapture}.</li>
 *   <li><b>Numeric values</b> — {@link #logValue(String, double)}
 *       feeds {@link ValueSink}s (CSV via {@link CsvValueLogSystem})
 *       for graphing, never the text sinks.</li>
 *   <li><b>Faults</b> — {@link #faults()} is the named-fault registry
 *       with counts, active/cleared state, and a one-line telemetry
 *       summary; see {@link FaultRegistry}.</li>
 *   <li><b>Throwables</b> — {@link #log(LogType, Throwable)} and the
 *       {@code warn}/{@code error} throwable forms log the full stack
 *       trace (the {@code (caption, data, throwable)} forms keep the
 *       short one-line summary).</li>
 * </ul>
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
    /** Default ring-buffer capacity: the last ~500 events. */
    public static final int DEFAULT_RING_BUFFER_CAPACITY = 500;

    private static final Set<LogSystem> loggers = new CopyOnWriteArraySet<>();
    private static final Set<ValueSink> valueSinks = new CopyOnWriteArraySet<>();
    private static volatile LogLevel minimumLevel = LogLevel.DEBUG;
    private static final AtomicLong sinkFailures = new AtomicLong();
    private static final FaultRegistry faults = new FaultRegistry();

    // Type filter state. Guarded by typeLock; read on every log call,
    // so isTypeEnabled takes the lock only for the set lookups.
    private static final Object typeLock = new Object();
    private static final Set<LogType> enabledTypes = new HashSet<>();
    private static final Set<LogType> disabledTypes = new HashSet<>();
    private static final Map<LogType, LogLevel> typeMinimumLevels = new HashMap<>();
    private static boolean allTypesEnabled;

    // Throttle state: call-site key to last delivered time (ms).
    private static final Map<String, Long> throttleLastMs = new HashMap<>();
    private static final int THROTTLE_KEY_LIMIT = 4096;

    // Dedupe state, guarded by dedupeLock.
    private static final Object dedupeLock = new Object();
    private static volatile boolean dedupeEnabled;
    private static LogType dedupeType;
    private static LogLevel dedupeLevel;
    private static String dedupeCaption;
    private static String dedupeData;
    private static long dedupeRepeats;
    private static long dedupedTotal;

    // Ring buffer, when enabled. Captures pre-filter events.
    private static volatile LogRingBuffer ringBuffer;
    private static volatile boolean ringBufferAutoDump;
    private static final ThreadLocal<Boolean> dumpingRingBuffer =
            new ThreadLocal<>();

    // Event/throttle clock; package-private hook so tests can drive
    // throttling deterministically instead of sleeping.
    private static volatile LongSupplier timeSource = System::currentTimeMillis;

    static {
        enabledTypes.add(LogType.UTILITY);
    }

    static void setTimeSourceForTesting(LongSupplier source) {
        timeSource = source == null ? System::currentTimeMillis : source;
    }

    private static long nowMs() {
        return timeSource.getAsLong();
    }

    private Logger() {}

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
     * Detaches every sink (text and value) and restores the defaults:
     * minimum level {@link LogLevel#DEBUG}, only
     * {@link LogType#UTILITY} enabled, no per-type minimums, dedupe
     * off, throttle history forgotten, ring buffer off, faults
     * forgotten. Does not uninstall {@link CrashCapture} — that is
     * {@link CrashCapture#uninstall()}'s job, explicitly.
     */
    public static void reset() {
        loggers.clear();
        valueSinks.clear();
        minimumLevel = LogLevel.DEBUG;
        sinkFailures.set(0);
        synchronized (typeLock) {
            enabledTypes.clear();
            enabledTypes.add(LogType.UTILITY);
            disabledTypes.clear();
            typeMinimumLevels.clear();
            allTypesEnabled = false;
        }
        synchronized (throttleLastMs) {
            throttleLastMs.clear();
        }
        synchronized (dedupeLock) {
            dedupeEnabled = false;
            dedupeType = null;
            dedupeLevel = null;
            dedupeCaption = null;
            dedupeData = null;
            dedupeRepeats = 0;
            dedupedTotal = 0;
        }
        ringBuffer = null;
        ringBufferAutoDump = false;
        faults.reset();
        setTimeSourceForTesting(null);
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

    /**
     * Raises the level floor for one type: events of {@code type}
     * below {@code level} are dropped, on top of the global minimum
     * (the effective floor is the higher of the two). Unlike the type
     * enable/disable filter, this also cuts that type's WARN/ERROR —
     * it is how one chatty subsystem gets silenced to errors-only
     * while everything else keeps logging. Does not enable the type:
     * a disabled type's DEBUG/INFO still need
     * {@link #enableType(LogType)}.
     */
    public static void setMinimumLevel(LogType type, LogLevel level) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(level, "level");
        synchronized (typeLock) {
            typeMinimumLevels.put(type, level);
        }
    }

    /** Removes {@code type}'s per-type floor (global minimum applies). */
    public static void clearMinimumLevel(LogType type) {
        Objects.requireNonNull(type, "type");
        synchronized (typeLock) {
            typeMinimumLevels.remove(type);
        }
    }

    /**
     * {@code type}'s per-type floor, or null when it has none (only
     * the global {@link #getMinimumLevel()} applies).
     */
    public static LogLevel getTypeMinimumLevel(LogType type) {
        Objects.requireNonNull(type, "type");
        synchronized (typeLock) {
            return typeMinimumLevels.get(type);
        }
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
     * Replaces the disabled set with exactly {@code types} (a
     * denylist): those types' DEBUG/INFO events are dropped and every
     * other type's — including ones not yet seen — reach the sinks.
     * {@code setDisabledTypes()} with no arguments enables everything,
     * like {@link #enableAllTypes()}. WARN/ERROR still pass either way.
     * The inverse of {@link #setEnabledTypes(LogType[])}: use this
     * when most types should log and only a few chatty ones shouldn't.
     */
    public static void setDisabledTypes(LogType... types) {
        Objects.requireNonNull(types, "types");
        synchronized (typeLock) {
            enabledTypes.clear();
            disabledTypes.clear();
            allTypesEnabled = true;
            for (LogType type : types) {
                disabledTypes.add(Objects.requireNonNull(type, "type"));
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
        LogLevel typeMinimum = getTypeMinimumLevel(type);
        if (typeMinimum != null && level.ordinal() < typeMinimum.ordinal()) {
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
        LogRingBuffer ring = ringBuffer;
        if (ring == null && !isEnabled(type, level)) {
            // Nothing is listening (or the filters drop it): skip the
            // timestamp and the iteration. Every node tick logs, so
            // this is on the hot path.
            return;
        }
        double timestampMs = nowMs();
        boolean dumpAfter = level == LogLevel.ERROR && ringBufferAutoDump
                && ring != null && dumpingRingBuffer.get() == null
                && isEnabled(type, level);
        if (ring != null && !dumpAfter) {
            // Pre-filter capture: the DEBUG lines filtering hid are
            // exactly the run-up a crash dump needs.
            ring.record(type, level, caption, data, timestampMs);
        }
        if (!isEnabled(type, level)) return;
        deliver(type, level, caption, data, timestampMs);
        if (dumpAfter) {
            // Dump before recording the error itself, so recording it
            // cannot evict the oldest run-up line from a full buffer.
            dumpRingBufferLocked(ring, -1, Integer.MAX_VALUE);
            // Recorded for history, but already delivered above, so
            // the next error's dump does not repeat it.
            ring.markDumped(
                    ring.record(type, level, caption, data, timestampMs));
        }
    }

    /**
     * Delivers one already-filtered event to every sink, applying
     * dedupe when enabled. Sink failures are isolated and counted.
     */
    private static void deliver(LogType type, LogLevel level, String caption,
                                String data, double timestampMs) {
        if (!dedupeEnabled) {
            deliverDirect(type, level, caption, data, timestampMs);
            return;
        }
        synchronized (dedupeLock) {
            if (dedupeEnabled && type == dedupeType && level == dedupeLevel
                    && caption.equals(dedupeCaption) && data.equals(dedupeData)) {
                dedupeRepeats++;
                dedupedTotal++;
                return;
            }
            flushDedupeLocked(timestampMs);
            if (dedupeEnabled) {
                dedupeType = type;
                dedupeLevel = level;
                dedupeCaption = caption;
                dedupeData = data;
                dedupeRepeats = 0;
            }
            deliverDirect(type, level, caption, data, timestampMs);
        }
    }

    /** Delivers bypassing dedupe and filters (summaries, dumps, crashes). */
    private static void deliverDirect(LogType type, LogLevel level,
                                      String caption, String data,
                                      double timestampMs) {
        for (LogSystem logger : loggers) {
            try {
                logger.log(type, level, caption, data, timestampMs);
            } catch (RuntimeException ignored) {
                // One broken sink must not break the caller or other sinks.
                sinkFailures.incrementAndGet();
            }
        }
    }

    /** Emits the pending repeat summary, if any. Caller holds dedupeLock. */
    private static void flushDedupeLocked(double timestampMs) {
        if (dedupeRepeats > 0 && dedupeCaption != null) {
            String summary = dedupeData + " (repeated " + dedupeRepeats
                    + (dedupeRepeats == 1 ? " more time)" : " more times)");
            deliverDirect(dedupeType, dedupeLevel, dedupeCaption, summary,
                    timestampMs);
        }
        dedupeRepeats = 0;
        dedupeType = null;
        dedupeLevel = null;
        dedupeCaption = null;
        dedupeData = null;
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

    // ----------------------------- Dedupe -----------------------------

    /**
     * Collapses consecutive identical events (same type, level,
     * caption, and data): the first is delivered immediately, repeats
     * are suppressed and counted, and when a different event arrives
     * (or {@link #flush()} is called) a summary line —
     * {@code "<data> (repeated N more times)"} under the same caption
     * — is delivered first. Off by default; turn it on when a loop
     * re-logs the same warning every iteration. Non-consecutive
     * repeats are not merged, and filtered-out events never enter
     * dedupe.
     */
    public static void setDedupeEnabled(boolean enabled) {
        synchronized (dedupeLock) {
            if (!enabled) {
                flushDedupeLocked(nowMs());
            }
            dedupeEnabled = enabled;
        }
    }

    public static boolean isDedupeEnabled() {
        return dedupeEnabled;
    }

    /** Total repeat events suppressed by dedupe since {@link #reset()}. */
    public static long getDedupedCount() {
        synchronized (dedupeLock) {
            return dedupedTotal;
        }
    }

    /**
     * Emits the pending dedupe repeat summary now, without waiting
     * for a different event. {@link #flush()} does this too.
     */
    public static void flushDedupe() {
        synchronized (dedupeLock) {
            flushDedupeLocked(nowMs());
        }
    }

    // ---------------------------- Throttle ----------------------------

    /**
     * Logs at most once per {@code intervalMs} for this call-site
     * {@code key}: the first call delivers, calls inside the interval
     * are dropped, the first call after it delivers again. The key is
     * yours to choose per call site ({@code "shooter-overspeed"});
     * different keys throttle independently, and the same key used
     * with different captions shares one budget. Returns true when
     * the event was delivered. An interval of 0 never throttles.
     * Filtered-out events (disabled type, below the minimum level)
     * do not consume the slot.
     */
    public static boolean logEvery(String key, long intervalMs,
                                   String caption, String data) {
        return logEvery(LogType.UTILITY, LogLevel.INFO, key, intervalMs,
                caption, data);
    }

    /** Typed/leveled {@link #logEvery(String, long, String, String)}. */
    public static boolean logEvery(LogType type, LogLevel level, String key,
                                   long intervalMs, String caption, String data) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(caption, "caption");
        Objects.requireNonNull(data, "data");
        if (intervalMs < 0) {
            throw new IllegalArgumentException("intervalMs < 0");
        }
        if (!isEnabled(type, level)) {
            return false;
        }
        if (!claimThrottleSlot(key, intervalMs)) {
            return false;
        }
        log(type, level, caption, data);
        return true;
    }

    /** Lazy {@link #logEvery(String, long, String, String)}. */
    public static boolean logEvery(String key, long intervalMs, String caption,
                                   Supplier<String> data) {
        return logEvery(LogType.UTILITY, LogLevel.INFO, key, intervalMs,
                caption, data);
    }

    /** Lazy typed/leveled throttle; message built only when delivered. */
    public static boolean logEvery(LogType type, LogLevel level, String key,
                                   long intervalMs, String caption,
                                   Supplier<String> data) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(caption, "caption");
        Objects.requireNonNull(data, "data");
        if (intervalMs < 0) {
            throw new IllegalArgumentException("intervalMs < 0");
        }
        if (!isEnabled(type, level)) {
            return false;
        }
        if (!claimThrottleSlot(key, intervalMs)) {
            return false;
        }
        log(type, level, caption, data);
        return true;
    }

    public static boolean debugEvery(String key, long intervalMs,
                                     String caption, String data) {
        return logEvery(LogType.UTILITY, LogLevel.DEBUG, key, intervalMs,
                caption, data);
    }

    public static boolean infoEvery(String key, long intervalMs,
                                    String caption, String data) {
        return logEvery(LogType.UTILITY, LogLevel.INFO, key, intervalMs,
                caption, data);
    }

    public static boolean warnEvery(String key, long intervalMs,
                                    String caption, String data) {
        return logEvery(LogType.UTILITY, LogLevel.WARN, key, intervalMs,
                caption, data);
    }

    public static boolean errorEvery(String key, long intervalMs,
                                     String caption, String data) {
        return logEvery(LogType.UTILITY, LogLevel.ERROR, key, intervalMs,
                caption, data);
    }

    /** Forgets all throttle history; the next call per key delivers. */
    public static void resetThrottles() {
        synchronized (throttleLastMs) {
            throttleLastMs.clear();
        }
    }

    private static boolean claimThrottleSlot(String key, long intervalMs) {
        if (intervalMs == 0) {
            return true;
        }
        long now = nowMs();
        synchronized (throttleLastMs) {
            Long last = throttleLastMs.get(key);
            if (last != null && now - last < intervalMs) {
                return false;
            }
            if (throttleLastMs.size() >= THROTTLE_KEY_LIMIT
                    && !throttleLastMs.containsKey(key)) {
                // Unbounded key growth (a key built from a value, say)
                // must not leak: forget history and start over.
                throttleLastMs.clear();
            }
            throttleLastMs.put(key, now);
            return true;
        }
    }

    // --------------------------- Ring buffer --------------------------

    /** Enables the ring buffer with the default capacity (500). */
    public static void enableRingBuffer() {
        enableRingBuffer(DEFAULT_RING_BUFFER_CAPACITY);
    }

    /**
     * Keeps the last {@code capacity} events in memory, captured
     * before type/level filtering, for dump-on-error and crash
     * reports. Re-enabling replaces the buffer (history is lost).
     * Off by default; {@link CrashCapture#install()} turns it on.
     */
    public static void enableRingBuffer(int capacity) {
        ringBuffer = new LogRingBuffer(capacity);
    }

    static void enableRingBufferIfAbsent() {
        if (ringBuffer == null) {
            enableRingBuffer();
        }
    }

    public static void disableRingBuffer() {
        ringBuffer = null;
        ringBufferAutoDump = false;
    }

    public static boolean isRingBufferEnabled() {
        return ringBuffer != null;
    }

    /** The ring buffer, or null when disabled. */
    public static LogRingBuffer getRingBuffer() {
        return ringBuffer;
    }

    /** Buffered lines in file format, oldest first; empty when off. */
    public static List<String> ringBufferLines() {
        LogRingBuffer ring = ringBuffer;
        return ring == null
                ? Collections.<String>emptyList() : ring.lines();
    }

    /**
     * When on, every delivered ERROR also dumps the ring buffer's
     * not-yet-dumped lines to the sinks (caption {@code "RingBuffer"},
     * level DEBUG, each line in file format with its original
     * timestamp), so the file shows the filtered DEBUG run-up to the
     * failure. Enabling this enables the ring buffer. Off by default:
     * the dump is for the file, and a telemetry sink will churn
     * through the lines under one caption.
     */
    public static void setRingBufferAutoDump(boolean autoDump) {
        if (autoDump) {
            enableRingBufferIfAbsent();
        }
        ringBufferAutoDump = autoDump;
    }

    public static boolean isRingBufferAutoDump() {
        return ringBufferAutoDump;
    }

    /**
     * Dumps the ring buffer's not-yet-dumped lines to the sinks now
     * (same form as the auto-dump) and returns them. Lines are marked
     * dumped, so a later error does not repeat them.
     */
    public static List<String> dumpRingBuffer() {
        LogRingBuffer ring = ringBuffer;
        if (ring == null) {
            return Collections.emptyList();
        }
        return dumpRingBufferLocked(ring, -1, Integer.MAX_VALUE);
    }

    private static List<String> dumpRingBufferLocked(LogRingBuffer ring,
                                                     long excludeSequence,
                                                     int maxLines) {
        List<LogRingBuffer.Entry> undumped = ring.drainUndumped();
        int start = Math.max(0, undumped.size() - maxLines);
        List<String> lines = new java.util.ArrayList<>();
        dumpingRingBuffer.set(Boolean.TRUE);
        try {
            for (int i = start; i < undumped.size(); i++) {
                LogRingBuffer.Entry entry = undumped.get(i);
                if (entry.getSequence() == excludeSequence) {
                    continue;
                }
                String line = entry.toLine();
                lines.add(line);
                deliverDirect(entry.getType(), LogLevel.DEBUG,
                        "RingBuffer", line, nowMs());
            }
        } finally {
            dumpingRingBuffer.remove();
        }
        return lines;
    }

    // ------------------------------ Flush -----------------------------

    /**
     * Emits any pending dedupe summary, then flushes every attached
     * sink (text and value) — async file writers drain their queues
     * before this returns. Call at OpMode stop, and it is what
     * {@link CrashCapture} calls before delegating a crash.
     */
    public static void flush() {
        flushDedupe();
        for (LogSystem logger : loggers) {
            try {
                logger.flush();
            } catch (RuntimeException ignored) {
                sinkFailures.incrementAndGet();
            }
        }
        for (ValueSink sink : valueSinks) {
            try {
                sink.flush();
            } catch (RuntimeException ignored) {
                sinkFailures.incrementAndGet();
            }
        }
    }

    // ------------------------------ Faults ----------------------------

    /**
     * The shared named-fault registry: raise/clear faults with counts
     * and active state, and show {@code Logger.faults().summary()} as
     * one telemetry line. See {@link FaultRegistry}.
     */
    public static FaultRegistry faults() {
        return faults;
    }

    // --------------------------- Numeric values -----------------------

    public static void attachValueSink(ValueSink sink) {
        valueSinks.add(Objects.requireNonNull(sink, "sink"));
    }

    public static void removeValueSink(ValueSink sink) {
        valueSinks.remove(Objects.requireNonNull(sink, "sink"));
    }

    /** True when a value of {@code type} would reach a value sink. */
    public static boolean isValueEnabled(LogType type) {
        Objects.requireNonNull(type, "type");
        return !valueSinks.isEmpty() && isTypeEnabled(type);
    }

    /**
     * Logs one numeric sample for graphing (see {@link ValueSink} and
     * {@link CsvValueLogSystem}). Untagged values are delivered by
     * default; they never reach the text sinks or telemetry.
     */
    public static void logValue(String name, double value) {
        logValue(LogType.UTILITY, name, value);
    }

    /**
     * Typed {@link #logValue(String, double)}: delivered only once
     * {@code type} is enabled, like DEBUG/INFO text events.
     */
    public static void logValue(LogType type, String name, double value) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(name, "name");
        if (!isValueEnabled(type)) {
            return;
        }
        double timestampMs = nowMs();
        for (ValueSink sink : valueSinks) {
            try {
                sink.logValue(type, name, value, timestampMs);
            } catch (RuntimeException ignored) {
                sinkFailures.incrementAndGet();
            }
        }
    }

    /** Logs every entry of {@code values} as an untagged sample. */
    public static void logValues(Map<String, Double> values) {
        logValues(LogType.UTILITY, values);
    }

    /** Logs every entry of {@code values} as a typed sample. */
    public static void logValues(LogType type, Map<String, Double> values) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(values, "values");
        for (Map.Entry<String, Double> entry : values.entrySet()) {
            logValue(type, entry.getKey(),
                    Objects.requireNonNull(entry.getValue(), "value"));
        }
    }

    /**
     * Throttled {@link #logValue(String, double)}: at most one sample
     * per {@code intervalMs} for this call-site {@code key} (shared
     * throttle budget with {@link #logEvery}, under a {@code value:}
     * prefix so text and value keys never collide). Returns true
     * when the sample was delivered.
     */
    public static boolean logValueEvery(String key, long intervalMs,
                                        String name, double value) {
        return logValueEvery(LogType.UTILITY, key, intervalMs, name, value);
    }

    /** Typed {@link #logValueEvery(String, long, String, double)}. */
    public static boolean logValueEvery(LogType type, String key,
                                        long intervalMs, String name,
                                        double value) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(name, "name");
        if (intervalMs < 0) {
            throw new IllegalArgumentException("intervalMs < 0");
        }
        if (!isValueEnabled(type)) {
            return false;
        }
        if (!claimThrottleSlot("value:" + key, intervalMs)) {
            return false;
        }
        logValue(type, name, value);
        return true;
    }

    // ---------------------------- Throwables --------------------------

    /** The full stack trace of {@code error} as a string. */
    public static String stackTrace(Throwable error) {
        Objects.requireNonNull(error, "error");
        StringWriter out = new StringWriter();
        error.printStackTrace(new PrintWriter(out));
        return out.toString().trim();
    }

    /**
     * Logs {@code error} at ERROR with its full stack trace, captioned
     * by the exception's simple class name.
     */
    public static void log(LogType type, Throwable error) {
        Objects.requireNonNull(error, "error");
        log(type, LogLevel.ERROR, error.getClass().getSimpleName(),
                stackTrace(error));
    }

    /** Logs {@code error} at ERROR under {@code caption}, full trace. */
    public static void log(String caption, Throwable error) {
        Objects.requireNonNull(error, "error");
        log(LogType.UTILITY, LogLevel.ERROR, caption, stackTrace(error));
    }

    /** Logs {@code error} at {@code level} under {@code caption}. */
    public static void log(LogLevel level, String caption, Throwable error) {
        Objects.requireNonNull(error, "error");
        log(LogType.UTILITY, level, caption, stackTrace(error));
    }

    /** Typed {@link #log(String, Throwable)} at ERROR, full trace. */
    public static void log(LogType type, String caption, Throwable error) {
        Objects.requireNonNull(error, "error");
        log(type, LogLevel.ERROR, caption, stackTrace(error));
    }

    /** Warn with the full stack trace (vs. the short summary form). */
    public static void warn(String caption, Throwable error) {
        Objects.requireNonNull(error, "error");
        log(LogType.UTILITY, LogLevel.WARN, caption, stackTrace(error));
    }

    /** Typed warn with the full stack trace. */
    public static void warn(LogType type, String caption, Throwable error) {
        Objects.requireNonNull(error, "error");
        log(type, LogLevel.WARN, caption, stackTrace(error));
    }

    /** Error with the full stack trace (vs. the short summary form). */
    public static void error(String caption, Throwable error) {
        Objects.requireNonNull(error, "error");
        log(LogType.UTILITY, LogLevel.ERROR, caption, stackTrace(error));
    }

    /** Typed error with the full stack trace. */
    public static void error(LogType type, String caption, Throwable error) {
        Objects.requireNonNull(error, "error");
        log(type, LogLevel.ERROR, caption, stackTrace(error));
    }

    /**
     * Crash path for {@link CrashCapture}: forces the crash event and
     * the ring buffer's last lines past every filter (a crash must
     * reach the file even when its type was disabled), then flushes.
     */
    static void dispatchCrash(Thread thread, Throwable error, int lastLines) {
        flushDedupe();
        double timestampMs = nowMs();
        LogRingBuffer ring = ringBuffer;
        long crashSequence = -1;
        if (ring != null) {
            crashSequence = ring.record(LogType.UTILITY, LogLevel.ERROR,
                    "Crash",
                    "Uncaught exception in thread '" + thread.getName() + "'",
                    timestampMs);
        }
        deliverDirect(LogType.UTILITY, LogLevel.ERROR, "Crash",
                "Uncaught exception in thread '" + thread.getName() + "':\n"
                        + stackTrace(error),
                timestampMs);
        if (ring != null && lastLines > 0) {
            dumpRingBufferLocked(ring, crashSequence, lastLines);
        }
        flush();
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
