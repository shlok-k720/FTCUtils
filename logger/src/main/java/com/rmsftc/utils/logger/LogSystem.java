package com.rmsftc.utils.logger;

/**
 * A sink for log events dispatched by {@link Logger}. Attach one or more
 * systems (telemetry, logcat, file, dashboard, ...) and every delivered
 * {@link Logger#log(String, String)} call reaches all of them.
 *
 * <p>Implement {@link #log(String, String, double)} for a plain sink, or
 * also override the level-aware or type-aware forms when the sink cares
 * about severity or {@link LogType} — {@link Logger} always dispatches
 * through the fullest form, whose defaults forward down to the plain
 * form. Type/level filtering happens in {@link Logger} before dispatch,
 * so a sink only ever sees events that passed the filters.
 */
@FunctionalInterface
public interface LogSystem {
    /**
     * Receives a log event.
     *
     * @param caption the event caption (a category string chosen by the caller)
     * @param data event-specific details
     * @param timeStampMs Unix epoch timestamp in milliseconds
     */
    void log(String caption, String data, double timeStampMs);

    /**
     * Receives a log event with its level. The default ignores the level
     * and forwards to {@link #log(String, String, double)}; override it
     * to route by severity (e.g. logcat's d/i/w/e).
     */
    default void log(LogLevel level, String caption, String data, double timeStampMs) {
        log(caption, data, timeStampMs);
    }

    /**
     * Receives a log event with its type and level — the form
     * {@link Logger} dispatches through. The default ignores the type
     * and forwards to the level-aware form; override it to render or
     * route by {@link LogType} (e.g. the file sink).
     */
    default void log(LogType type, LogLevel level, String caption, String data,
                     double timeStampMs) {
        log(level, caption, data, timeStampMs);
    }

    /**
     * Flushes anything this sink has buffered (an async file writer's
     * queue, say) so delivered events reach their destination.
     * {@link Logger#flush()} calls this on every attached sink, and
     * {@link CrashCapture} flushes before delegating a crash. The
     * default does nothing — most sinks are unbuffered.
     */
    default void flush() {}
}
