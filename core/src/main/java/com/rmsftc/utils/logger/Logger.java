package com.rmsftc.utils.logger;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * A static log-event bus: code anywhere calls {@link #log(String, String)}
 * with a caption and details, and every attached {@link LogSystem} receives
 * the event with a timestamp. When nothing is attached, logging is a no-op,
 * so hot paths (e.g. behavior-tree ticks) can log unconditionally.
 *
 * <p>Generic equivalent of BehaviorArchitectures' {@code util} Logger, kept
 * API-compatible (minus that library's own caption constants, which stay
 * with it) so that library can swap its {@code util} module for this one
 * later.
 */
public class Logger {
    private static final Set<LogSystem> loggers = new CopyOnWriteArraySet<>();
    private static volatile LogLevel minimumLevel = LogLevel.DEBUG;

    public Logger() {}

    public static void reset() {
        loggers.clear();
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
     * Adapts a plain (caption, message) consumer — the shape other
     * libraries' log hooks use — into an attached {@link LogSystem}.
     * Returns the system so it can be removed later.
     */
    public static LogSystem attachSink(BiConsumer<String, String> sink) {
        Objects.requireNonNull(sink, "sink");
        LogSystem system = (caption, data, timeStampMs) -> sink.accept(caption, data);
        attachLogger(system);
        return system;
    }

    public static void log(String caption, String data) {
        log(LogLevel.INFO, caption, data);
    }

    public static void log(LogLevel level, String caption, String data) {
        Objects.requireNonNull(caption, "caption");
        Objects.requireNonNull(data, "data");
        // Nothing is listening: skip the timestamp and the iteration.
        // Every node tick logs, so this is on the hot path.
        if (loggers.isEmpty() || level.ordinal() < minimumLevel.ordinal()) return;

        double timestampMs = System.currentTimeMillis();
        for (LogSystem logger : loggers) {
            try {
                logger.log(caption, data, timestampMs);
            } catch (RuntimeException ignored) {
                // One broken sink must not break the caller or other sinks.
            }
        }
    }

    /** Lazy form: the message is only built if someone will receive it. */
    public static void log(LogLevel level, String caption, Supplier<String> data) {
        if (loggers.isEmpty() || level.ordinal() < minimumLevel.ordinal()) return;
        log(level, caption, data.get());
    }

    public static void debug(String caption, String data) {
        log(LogLevel.DEBUG, caption, data);
    }

    public static void warn(String caption, String data) {
        log(LogLevel.WARN, caption, data);
    }

    public static void error(String caption, String data) {
        log(LogLevel.ERROR, caption, data);
    }
}
