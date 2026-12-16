package com.rmsftc.utils.logger;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.Objects;

/**
 * A {@link ValueSink} writing numeric samples as CSV for graphing
 * after the match (spreadsheet, Python, AdvantageScope-style tools):
 *
 * <pre>
 * timestamp_ms,name,value
 * 1765844224123,shooterRpm,3120.5
 * 1765844224123,batteryVoltage,12.87
 * 1765844224143,shooterRpm,3118.0
 * </pre>
 *
 * <p>Long format (one row per sample, series distinguished by
 * {@code name}) rather than one column per series, because series
 * come and go over a match and a wide header would have to be known
 * up front. Names containing commas, quotes, or newlines are quoted
 * per RFC 4180. Values use {@link Double#toString(double)} full
 * precision; {@code NaN} and infinities are written as-is.
 *
 * <p>Shares {@link FileLogSystem}'s file behavior through
 * {@link LogFileOptions}: append mode, parent directories created,
 * optional rotation/size caps (delete oldest) and async batched
 * writing — values at loop rate are exactly what async is for. The
 * CSV header is written only into an empty file (and after each
 * rotation), never repeated mid-file on append. {@link #close()} at
 * OpMode stop; writes after close are dropped and counted.
 *
 * <pre>
 * CsvValueLogSystem values = CsvValueLogSystem.forSession(
 *         new File("/sdcard/FIRST/logs"), session,
 *         new LogFileOptions().asyncQueueCapacity(4096).maxFiles(20));
 * Logger.attachValueSink(values);
 * Logger.logValue("shooterRpm", rpm);
 * </pre>
 */
public class CsvValueLogSystem implements ValueSink, Closeable {
    /** Default CSV file on Control Hub shared storage. */
    public static final String DEFAULT_PATH = "/sdcard/FIRST/ftcutils-values.csv";

    /** The CSV header row. */
    public static final String HEADER = "timestamp_ms,name,value";

    private final RotatingFileWriter writer;

    /** Appends to {@link #DEFAULT_PATH}. */
    public CsvValueLogSystem() throws IOException {
        this(new File(DEFAULT_PATH), null, false);
    }

    /** Appends to {@code file}, creating parent directories as needed. */
    public CsvValueLogSystem(File file) throws IOException {
        this(file, null, false);
    }

    /** Appends to {@code file} with rotation/async options. */
    public CsvValueLogSystem(File file, LogFileOptions options) throws IOException {
        this(file, options, false);
    }

    private CsvValueLogSystem(File file, LogFileOptions options,
                              boolean pruneSiblings) throws IOException {
        this.writer = new RotatingFileWriter(
                Objects.requireNonNull(file, "file"), options,
                Collections.singletonList(HEADER),
                RotatingFileWriter.HEADER_IF_EMPTY, pruneSiblings);
    }

    /**
     * A per-OpMode CSV file in {@code directory}, named after the
     * session ({@code 2026-12-15_213704_RedAuto.csv}), pruning older
     * {@code .csv} files there when the options cap count/total.
     */
    public static CsvValueLogSystem forSession(File directory, LogSession session)
            throws IOException {
        return forSession(directory, session, null);
    }

    /** Like {@link #forSession(File, LogSession)} with options. */
    public static CsvValueLogSystem forSession(File directory, LogSession session,
                                               LogFileOptions options)
            throws IOException {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(session, "session");
        File file = new File(directory, session.fileName(".csv"));
        // Same-second restart: do not merge two runs into one file.
        int suffix = 2;
        while (file.exists() && file.length() > 0) {
            String name = session.fileName(".csv");
            file = new File(directory,
                    name.substring(0, name.length() - 4) + "-" + suffix + ".csv");
            suffix++;
        }
        return new CsvValueLogSystem(file, options, true);
    }

    /** The file this sink appends to. */
    public File getFile() {
        return writer.getFile();
    }

    /** True until {@link #close()} is called. */
    public boolean isOpen() {
        return writer.isOpen();
    }

    /** Samples dropped because the sink was closed or a write failed. */
    public long getFailureCount() {
        return writer.getFailureCount();
    }

    /** Samples dropped because the async queue was full (oldest first). */
    public long getDroppedCount() {
        return writer.getDroppedCount();
    }

    /** Samples waiting in the async queue (0 when synchronous). */
    public int getQueuedCount() {
        return writer.getQueuedCount();
    }

    @Override
    public void logValue(LogType type, String name, double value,
                         double timeStampMs) {
        Objects.requireNonNull(name, "name");
        writer.writeLine((long) timeStampMs + "," + escape(name) + ","
                + Double.toString(value));
    }

    @Override
    public void flush() {
        writer.flush();
    }

    /** Drains (async), flushes, and closes. Idempotent; never throws. */
    @Override
    public void close() {
        writer.close();
    }

    /** RFC 4180 quoting for a CSV field, only when needed. */
    public static String escape(String field) {
        Objects.requireNonNull(field, "field");
        if (field.indexOf(',') < 0 && field.indexOf('"') < 0
                && field.indexOf('\n') < 0 && field.indexOf('\r') < 0) {
            return field;
        }
        return '"' + field.replace("\"", "\"\"") + '"';
    }
}
