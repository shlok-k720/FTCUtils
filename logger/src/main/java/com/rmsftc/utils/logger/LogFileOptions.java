package com.rmsftc.utils.logger;

import java.util.Objects;

/**
 * Size, rotation, and writing options shared by the file sinks
 * ({@link FileLogSystem} and {@link CsvValueLogSystem}). Every option
 * defaults to the historical behavior — append forever, write
 * synchronously, flush per line — so passing no options changes
 * nothing; opt in per sink:
 *
 * <pre>
 * LogFileOptions options = new LogFileOptions()
 *         .maxFileBytes(2_000_000)   // rotate a file past ~2 MB
 *         .maxFiles(20)              // keep the newest 20 files
 *         .maxTotalBytes(20_000_000) // and at most ~20 MB in total
 *         .asyncQueueCapacity(1024); // write on a background thread
 * </pre>
 *
 * <p>Rotation: when the current file would grow past
 * {@link #maxFileBytes(long)}, it is renamed {@code name.log.1}
 * (older rotations shift to {@code .2}, {@code .3}, ...) and a fresh
 * file starts, header included. {@link #maxFiles(int)} and
 * {@link #maxTotalBytes(long)} then delete the oldest files first —
 * rotated siblings for a plain file, and for a per-session file
 * ({@link FileLogSystem#forSession}) the other session files in the
 * same directory too, which is what keeps a season of per-OpMode
 * logs from filling the hub. Pruning runs when a sink opens and
 * after each rotation; the current file is never deleted.
 *
 * <p>Async writing: with {@link #asyncQueueCapacity(int)} above zero,
 * log calls only format and enqueue the line; a daemon writer thread
 * batches up to {@link #batchSize(int)} lines per flush. The queue is
 * bounded and drops the <em>oldest</em> queued line when full (the
 * newest lines are the ones that explain a crash), counting drops in
 * the sink's {@code getDroppedCount()}. {@code flush()} and
 * {@code close()} wait for the queue to drain, so a crash handler
 * that flushes does not lose queued lines.
 */
public final class LogFileOptions {
    private long maxFileBytes;
    private int maxFiles;
    private long maxTotalBytes;
    private int asyncQueueCapacity;
    private int batchSize = 64;
    private LogSession session;

    /** Historical defaults: unbounded, synchronous, no header. */
    public LogFileOptions() {}

    /** Copy constructor, so a shared base options object can be tweaked. */
    public LogFileOptions(LogFileOptions other) {
        Objects.requireNonNull(other, "other");
        this.maxFileBytes = other.maxFileBytes;
        this.maxFiles = other.maxFiles;
        this.maxTotalBytes = other.maxTotalBytes;
        this.asyncQueueCapacity = other.asyncQueueCapacity;
        this.batchSize = other.batchSize;
        this.session = other.session;
    }

    /**
     * Rotate the current file once it would grow past this many
     * bytes. 0 (default) means never rotate.
     */
    public LogFileOptions maxFileBytes(long maxFileBytes) {
        if (maxFileBytes < 0) {
            throw new IllegalArgumentException("maxFileBytes < 0");
        }
        this.maxFileBytes = maxFileBytes;
        return this;
    }

    /**
     * Keep at most this many log files (current + rotated/session
     * siblings), deleting the oldest. 0 (default) means keep all.
     */
    public LogFileOptions maxFiles(int maxFiles) {
        if (maxFiles < 0) {
            throw new IllegalArgumentException("maxFiles < 0");
        }
        this.maxFiles = maxFiles;
        return this;
    }

    /**
     * Keep the log files at most this many bytes in total, deleting
     * the oldest first. The current file alone may exceed it (it is
     * never deleted). 0 (default) means no total cap.
     */
    public LogFileOptions maxTotalBytes(long maxTotalBytes) {
        if (maxTotalBytes < 0) {
            throw new IllegalArgumentException("maxTotalBytes < 0");
        }
        this.maxTotalBytes = maxTotalBytes;
        return this;
    }

    /**
     * Write on a background thread through a bounded queue of this
     * many lines, dropping the oldest when full. 0 (default) writes
     * synchronously on the caller's thread, flushing every line.
     */
    public LogFileOptions asyncQueueCapacity(int asyncQueueCapacity) {
        if (asyncQueueCapacity < 0) {
            throw new IllegalArgumentException("asyncQueueCapacity < 0");
        }
        this.asyncQueueCapacity = asyncQueueCapacity;
        return this;
    }

    /** Lines the async writer drains per flush. Default 64. */
    public LogFileOptions batchSize(int batchSize) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize < 1");
        }
        this.batchSize = batchSize;
        return this;
    }

    /**
     * Write this session's {@link LogSession#headerLines() header} at
     * the top of the file (and again after each rotation). Set
     * automatically by {@link FileLogSystem#forSession}.
     */
    public LogFileOptions session(LogSession session) {
        this.session = session;
        return this;
    }

    public long getMaxFileBytes() {
        return maxFileBytes;
    }

    public int getMaxFiles() {
        return maxFiles;
    }

    public long getMaxTotalBytes() {
        return maxTotalBytes;
    }

    public int getAsyncQueueCapacity() {
        return asyncQueueCapacity;
    }

    public int getBatchSize() {
        return batchSize;
    }

    /** The session header to write, or null for none. */
    public LogSession getSession() {
        return session;
    }

    /** True when async writing is enabled. */
    public boolean isAsync() {
        return asyncQueueCapacity > 0;
    }
}
