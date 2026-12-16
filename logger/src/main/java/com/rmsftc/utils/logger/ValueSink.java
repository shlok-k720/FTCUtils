package com.rmsftc.utils.logger;

/**
 * A sink for numeric values logged with
 * {@link Logger#logValue(String, double)} — shooter RPM, battery
 * voltage, loop time, pose error: anything you want to graph after
 * the match rather than read as text. {@link CsvValueLogSystem} is
 * the ready-made CSV file sink; implement this for a dashboard or
 * in-memory sink.
 *
 * <p>Value events are filtered like DEBUG/INFO log events: untagged
 * ({@link LogType#UTILITY}) values are delivered by default, a
 * module's typed values only once its type is enabled — so numeric
 * logging cannot clutter anything by accident. They never reach the
 * text {@link LogSystem} sinks.
 */
@FunctionalInterface
public interface ValueSink {
    /**
     * Receives one numeric sample.
     *
     * @param type the value's {@link LogType}
     * @param name the series name (e.g. {@code "shooterRpm"})
     * @param value the sample
     * @param timeStampMs Unix epoch timestamp in milliseconds
     */
    void logValue(LogType type, String name, double value, double timeStampMs);

    /** Flushes buffered samples. Default: nothing buffered. */
    default void flush() {}
}
