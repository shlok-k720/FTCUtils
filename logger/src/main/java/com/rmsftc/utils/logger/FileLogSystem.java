package com.rmsftc.utils.logger;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;

/**
 * A {@link LogSystem} that appends every delivered event to a file, one
 * timestamped line per event with its {@link LogType} and level:
 *
 * <pre>
 * 2026-12-15 21:37:04.123 [INFO] [UTILITY] Daemon: registered daemon 'clock'
 * 2026-12-15 21:37:05.010 [WARN] [CMD1] Scheduler: command overran its budget
 * </pre>
 *
 * <p>The default file is {@link #DEFAULT_PATH}
 * ({@code /sdcard/FIRST/ftcutils.log}, on the Control Hub's shared
 * storage, next to the other FIRST files), appended to forever. For a
 * folder of per-OpMode logs instead, use
 * {@link #forSession(File, LogSession, LogFileOptions)}: the file is
 * named {@code 2026-12-15_213704_RedAuto.log}, starts with the
 * session header (start time, OpMode, versions, battery), and older
 * session files are pruned when the options cap the count or total
 * size. {@link LogFileOptions} also enables rotation past a size cap
 * (oldest deleted) and async batched writing through a bounded
 * drop-oldest queue; with no options the historical behavior is
 * preserved exactly.
 *
 * <p>{@link Logger}'s type/level filtering applies before dispatch, so
 * the file gets exactly what telemetry gets: {@link LogType#UTILITY}
 * plus WARN/ERROR by default, other types once enabled. (The ring
 * buffer is where filtered DEBUG lines survive for a crash dump.)
 *
 * <p>Lifecycle: construct it (which opens the file — an
 * {@link IOException} here means the path is unwritable, and the caller
 * decides what to do), attach it, and {@link #close()} it when the
 * OpMode ends. Synchronous mode flushes every line, so a crash or
 * power loss does not lose the tail of the log; async mode flushes
 * per batch and on {@link #flush()} (which {@link CrashCapture}
 * calls). {@code close()} is idempotent, drains the async queue, and
 * events after it are dropped and counted in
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

    /** Default directory for per-session log files. */
    public static final String DEFAULT_DIRECTORY = "/sdcard/FIRST/logs";

    private final RotatingFileWriter writer;

    /** Appends to {@link #DEFAULT_PATH}. */
    public FileLogSystem() throws IOException {
        this(new File(DEFAULT_PATH), null, false, null);
    }

    /** Appends to the file at {@code path}, creating parents as needed. */
    public FileLogSystem(String path) throws IOException {
        this(new File(Objects.requireNonNull(path, "path")), null, false, null);
    }

    /** Appends to {@code file}, creating parent directories as needed. */
    public FileLogSystem(File file) throws IOException {
        this(file, null, false, null);
    }

    /**
     * Appends to {@code file} with rotation/size/async options; when
     * the options carry a {@link LogSession}, its header is written
     * at the top (and after each rotation).
     */
    public FileLogSystem(File file, LogFileOptions options) throws IOException {
        this(file, options, false, null);
    }

    private FileLogSystem(File file, LogFileOptions options,
                          boolean pruneSiblings,
                          CountDownLatch writerGate) throws IOException {
        LogSession session = options == null ? null : options.getSession();
        this.writer = new RotatingFileWriter(
                Objects.requireNonNull(file, "file"), options,
                session == null
                        ? Collections.<String>emptyList()
                        : session.headerLines(),
                RotatingFileWriter.HEADER_ALWAYS, pruneSiblings, writerGate);
    }

    /** Test hook: async writer thread waits on {@code gate} first. */
    static FileLogSystem forTest(File file, LogFileOptions options,
                                 CountDownLatch gate) throws IOException {
        return new FileLogSystem(file, options, false, gate);
    }

    /**
     * A per-OpMode log file in {@code directory}, named after the
     * session with its header at the top. When the options cap
     * {@link LogFileOptions#maxFiles(int)} or
     * {@link LogFileOptions#maxTotalBytes(long)}, older {@code .log}
     * files in the directory are deleted oldest-first on open and
     * after each rotation.
     */
    public static FileLogSystem forSession(File directory, LogSession session)
            throws IOException {
        return forSession(directory, session, null);
    }

    /** Like {@link #forSession(File, LogSession)} with options. */
    public static FileLogSystem forSession(File directory, LogSession session,
                                           LogFileOptions options)
            throws IOException {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(session, "session");
        File file = session.fileIn(directory);
        // Same-second restart: do not merge two runs into one file.
        int suffix = 2;
        while (file.exists() && file.length() > 0) {
            String name = session.fileName();
            file = new File(directory,
                    name.substring(0, name.length() - 4) + "-" + suffix + ".log");
            suffix++;
        }
        LogFileOptions effective = options == null
                ? new LogFileOptions() : new LogFileOptions(options);
        effective.session(session);
        return new FileLogSystem(file, effective, true, null);
    }

    /** The file this sink appends to. */
    public File getFile() {
        return writer.getFile();
    }

    /** True until {@link #close()} is called. */
    public boolean isOpen() {
        return writer.isOpen();
    }

    /**
     * Events dropped because the sink was closed or a write failed.
     * Nonzero means the file on disk is missing lines.
     */
    public long getFailureCount() {
        return writer.getFailureCount();
    }

    /** Events dropped because the async queue was full (oldest first). */
    public long getDroppedCount() {
        return writer.getDroppedCount();
    }

    /** Events waiting in the async queue (0 when synchronous). */
    public int getQueuedCount() {
        return writer.getQueuedCount();
    }

    @Override
    public void log(String caption, String data, double timeStampMs) {
        log(LogType.UTILITY, LogLevel.INFO, caption, data, timeStampMs);
    }

    @Override
    public void log(LogType type, LogLevel level, String caption,
                    String data, double timeStampMs) {
        writer.writeLine(LogFormat.format(type, level, caption, data, timeStampMs));
    }

    /**
     * Flushes buffered lines to disk; async mode waits for the queue
     * to drain. {@link CrashCapture} calls this through
     * {@link Logger#flush()} before delegating a crash.
     */
    @Override
    public void flush() {
        writer.flush();
    }

    /** Drains (async), flushes, and closes. Idempotent; never throws. */
    @Override
    public void close() {
        writer.close();
    }
}
