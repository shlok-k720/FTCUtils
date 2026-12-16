package com.rmsftc.utils.logger;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Objects;

/**
 * A {@link LogSystem} that appends every delivered event to a file, one
 * timestamped line per event with its {@link LogType} and level:
 *
 * <pre>
 * 2026-12-15 21:37:04.123 [INFO] [UTILITY] com.rmsftc.utils: Daemon: registered daemon 'clock'
 * 2026-12-15 21:37:05.010 [WARN] [CMD1] Scheduler: command overran its budget
 * </pre>
 *
 * <p>The default file is {@link #DEFAULT_PATH}
 * ({@code /sdcard/FIRST/ftcutils.log}, on the Control Hub's shared
 * storage, next to the other FIRST files); pass a {@link File} or path
 * to write elsewhere (a per-OpMode or per-match filename, say). The
 * file is appended to, never truncated, and parent directories are
 * created. It grows without bound — delete or rename it between events
 * if that matters.
 *
 * <p>{@link Logger}'s type/level filtering applies before dispatch, so
 * the file gets exactly what telemetry gets: {@link LogType#UTILITY}
 * plus WARN/ERROR by default, other types once enabled.
 *
 * <p>Lifecycle: construct it (which opens the file — an
 * {@link IOException} here means the path is unwritable, and the caller
 * decides what to do), attach it, and {@link #close()} it when the
 * OpMode ends. Every line is flushed as written, so a crash or power
 * loss does not lose the tail of the log; {@code close()} is idempotent
 * and events after it are dropped and counted in
 * {@link #getFailureCount()}, as are write failures. Logging through a
 * broken file sink never throws into the caller.
 *
 * <pre>
 * FileLogSystem fileLog = new FileLogSystem();
 * Logger.attachLogger(fileLog);
 * // ... at OpMode stop:
 * Logger.removeLogger(fileLog);
 * fileLog.close();
 * </pre>
 *
 * <p>Uses only {@code java.io} with the {@code "UTF-8"} charset name —
 * safe on the Control Hub's API 24 runtime (no {@code java.nio.file},
 * no {@code StandardCharsets}).
 */
public class FileLogSystem implements LogSystem, Closeable {
    /** Default log file on Control Hub shared storage. */
    public static final String DEFAULT_PATH = "/sdcard/FIRST/ftcutils.log";

    private final File file;
    private final BufferedWriter writer;
    private final SimpleDateFormat timestampFormat =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
    private boolean closed;
    private long failureCount;

    /** Appends to {@link #DEFAULT_PATH}. */
    public FileLogSystem() throws IOException {
        this(new File(DEFAULT_PATH));
    }

    /** Appends to the file at {@code path}, creating parents as needed. */
    public FileLogSystem(String path) throws IOException {
        this(new File(Objects.requireNonNull(path, "path")));
    }

    /** Appends to {@code file}, creating parent directories as needed. */
    public FileLogSystem(File file) throws IOException {
        this.file = Objects.requireNonNull(file, "file");
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists()) {
            // Best effort: if this fails, the open below throws the
            // real error with the path in it.
            parent.mkdirs();
        }
        this.writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file, true), "UTF-8"));
    }

    /** The file this sink appends to. */
    public File getFile() {
        return file;
    }

    /** True until {@link #close()} is called. */
    public synchronized boolean isOpen() {
        return !closed;
    }

    /**
     * Events dropped because the sink was closed or a write failed.
     * Nonzero means the file on disk is missing lines.
     */
    public synchronized long getFailureCount() {
        return failureCount;
    }

    @Override
    public void log(String caption, String data, double timeStampMs) {
        log(LogType.UTILITY, LogLevel.INFO, caption, data, timeStampMs);
    }

    @Override
    public synchronized void log(LogType type, LogLevel level, String caption,
                                 String data, double timeStampMs) {
        if (closed) {
            failureCount++;
            return;
        }
        try {
            writer.write(timestampFormat.format(new Date((long) timeStampMs)));
            writer.write(" [");
            writer.write(level.name());
            writer.write("] [");
            writer.write(type.label());
            writer.write("] ");
            writer.write(caption);
            writer.write(": ");
            writer.write(data);
            writer.newLine();
            // Flush per line: the last lines before a crash are the
            // ones that matter, and filtering keeps the volume low.
            writer.flush();
        } catch (IOException e) {
            failureCount++;
        }
    }

    /** Flushes and closes the file. Idempotent; never throws. */
    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        try {
            writer.flush();
            writer.close();
        } catch (IOException e) {
            failureCount++;
        }
    }
}
