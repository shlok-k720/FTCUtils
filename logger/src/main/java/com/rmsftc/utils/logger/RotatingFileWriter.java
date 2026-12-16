package com.rmsftc.utils.logger;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The file-writing engine behind {@link FileLogSystem} and
 * {@link CsvValueLogSystem}: appends formatted lines to a file with
 * an optional header, size rotation (delete oldest), total/count
 * pruning, and optional async batched writing through a bounded
 * drop-oldest queue. Package-private — the sinks own the public API
 * and the line format; this owns the file.
 *
 * <p>Never throws into a log call: write failures and writes after
 * close are counted in {@link #getFailureCount()}, async queue drops
 * in {@link #getDroppedCount()}. Only opening the file in the
 * constructor throws {@link IOException}, so the caller learns at
 * setup time that the path is unwritable.
 */
final class RotatingFileWriter {
    /** Write the header on every open/rotation (session logs). */
    static final int HEADER_ALWAYS = 0;
    /** Write the header only into an empty file (CSV: no repeats). */
    static final int HEADER_IF_EMPTY = 1;

    private final File file;
    private final LogFileOptions options;
    private final List<String> headerLines;
    private final int headerMode;
    /** Prune same-extension siblings too (per-session files). */
    private final boolean pruneSiblings;
    /** Test hook: writer thread waits on this before its first batch. */
    private final CountDownLatch writerGate;

    private final Object lock = new Object();
    private BufferedWriter writer;      // guarded by lock
    private long currentBytes;          // guarded by lock
    private boolean closed;             // guarded by lock
    private long failureCount;          // guarded by lock
    private long droppedCount;          // guarded by lock

    private final ArrayBlockingQueue<Object> queue; // null when sync
    private final Thread writerThread;              // null when sync
    private volatile boolean writerRunning;

    RotatingFileWriter(File file, LogFileOptions options,
                       List<String> headerLines, int headerMode,
                       boolean pruneSiblings) throws IOException {
        this(file, options, headerLines, headerMode, pruneSiblings, null);
    }

    RotatingFileWriter(File file, LogFileOptions options,
                       List<String> headerLines, int headerMode,
                       boolean pruneSiblings,
                       CountDownLatch writerGate) throws IOException {
        this.file = Objects.requireNonNull(file, "file");
        this.options = options == null ? new LogFileOptions() : options;
        this.headerLines = headerLines == null
                ? Collections.<String>emptyList() : headerLines;
        this.headerMode = headerMode;
        this.pruneSiblings = pruneSiblings;
        this.writerGate = writerGate;
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists()) {
            // Best effort: if this fails, the open below throws the
            // real error with the path in it.
            parent.mkdirs();
        }
        synchronized (lock) {
            openLocked(true);
            pruneLocked();
        }
        if (this.options.isAsync()) {
            queue = new ArrayBlockingQueue<>(this.options.getAsyncQueueCapacity());
            writerRunning = true;
            writerThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    writerLoop();
                }
            }, "FTCUtils-log-writer-" + file.getName());
            writerThread.setDaemon(true);
            writerThread.start();
        } else {
            queue = null;
            writerThread = null;
        }
    }

    File getFile() {
        return file;
    }

    boolean isOpen() {
        synchronized (lock) {
            return !closed;
        }
    }

    long getFailureCount() {
        synchronized (lock) {
            return failureCount;
        }
    }

    long getDroppedCount() {
        synchronized (lock) {
            return droppedCount;
        }
    }

    int getQueuedCount() {
        return queue == null ? 0 : queue.size();
    }

    /**
     * Appends one formatted line (without its newline). Synchronous
     * mode writes and flushes before returning; async mode enqueues,
     * dropping the oldest queued line when the queue is full.
     */
    void writeLine(String line) {
        if (queue == null) {
            synchronized (lock) {
                if (closed) {
                    failureCount++;
                    return;
                }
                writeLocked(line);
                flushLocked();
            }
            return;
        }
        synchronized (lock) {
            if (closed) {
                failureCount++;
                return;
            }
        }
        if (!queue.offer(line)) {
            // Full: drop the oldest queued line (never a flush
            // marker — a caller is waiting on it), then enqueue.
            Object dropped = queue.poll();
            if (dropped instanceof CountDownLatch) {
                queue.offer(dropped); // put the marker back, drop next
                dropped = queue.poll();
                if (dropped instanceof CountDownLatch) {
                    queue.offer(dropped);
                    dropped = null;
                }
            }
            synchronized (lock) {
                if (dropped instanceof String) {
                    droppedCount++;
                }
            }
            if (!queue.offer(line)) {
                synchronized (lock) {
                    droppedCount++;
                }
            }
        }
    }

    /**
     * Flushes everything written so far. Async mode waits until the
     * writer thread has drained the queue up to this point — this is
     * what a crash handler calls so queued lines reach disk.
     */
    void flush() {
        if (queue == null) {
            synchronized (lock) {
                if (!closed) {
                    flushLocked();
                }
            }
            return;
        }
        CountDownLatch drained = new CountDownLatch(1);
        // Markers are never dropped; if the queue is full, wait for
        // room rather than losing the flush.
        try {
            while (!queue.offer(drained, 100, TimeUnit.MILLISECONDS)) {
                if (!writerRunning) {
                    return;
                }
            }
            drained.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Drains (async), flushes, and closes. Idempotent; never throws. */
    void close() {
        Thread thread;
        synchronized (lock) {
            if (closed) return;
            closed = true;
            thread = writerThread;
        }
        if (thread != null) {
            // Let the writer drain what is already queued, then stop.
            writerRunning = false;
            try {
                thread.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        synchronized (lock) {
            try {
                writer.flush();
                writer.close();
            } catch (IOException e) {
                failureCount++;
            }
        }
    }

    // ------------------------- writer thread -------------------------

    private void writerLoop() {
        if (writerGate != null) {
            try {
                writerGate.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        List<Object> batch = new ArrayList<>();
        while (writerRunning || !queue.isEmpty()) {
            Object first;
            try {
                first = queue.poll(100, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (first == null) {
                continue;
            }
            batch.clear();
            batch.add(first);
            queue.drainTo(batch, options.getBatchSize() - 1);
            synchronized (lock) {
                for (Object item : batch) {
                    if (item instanceof String) {
                        writeLocked((String) item);
                    }
                }
                flushLocked();
            }
            for (Object item : batch) {
                if (item instanceof CountDownLatch) {
                    ((CountDownLatch) item).countDown();
                }
            }
        }
        // Release any flush waiter that raced with close().
        Object item;
        while ((item = queue.poll()) != null) {
            if (item instanceof CountDownLatch) {
                ((CountDownLatch) item).countDown();
            }
        }
    }

    // --------------------- file handling (locked) --------------------

    private void openLocked(boolean append) throws IOException {
        currentBytes = append && file.exists() ? file.length() : 0;
        writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file, append), "UTF-8"));
        if (!headerLines.isEmpty()
                && (headerMode == HEADER_ALWAYS || currentBytes == 0)) {
            for (String header : headerLines) {
                writeRawLocked(header);
            }
            writer.flush();
        }
    }

    private void writeLocked(String line) {
        long lineBytes = utf8Length(line) + 1;
        if (options.getMaxFileBytes() > 0 && currentBytes > 0
                && currentBytes + lineBytes > options.getMaxFileBytes()) {
            rotateLocked();
        }
        try {
            writeRawLocked(line);
        } catch (IOException e) {
            failureCount++;
        }
    }

    private void writeRawLocked(String line) throws IOException {
        writer.write(line);
        writer.newLine();
        currentBytes += utf8Length(line) + 1;
    }

    private void flushLocked() {
        try {
            writer.flush();
        } catch (IOException e) {
            failureCount++;
        }
    }

    /** name.log -> name.log.1, shifting older rotations up. */
    private void rotateLocked() {
        try {
            writer.flush();
            writer.close();
        } catch (IOException e) {
            failureCount++;
        }
        int maxFiles = options.getMaxFiles();
        // Shift from the top down so nothing is overwritten. With no
        // count cap, shift up to a sane ceiling and prune by total.
        int ceiling = maxFiles > 0 ? maxFiles : 100;
        for (int i = ceiling - 1; i >= 1; i--) {
            File from = rotatedFile(i);
            if (from.exists()) {
                File to = rotatedFile(i + 1);
                if (maxFiles > 0 && i + 1 >= maxFiles) {
                    from.delete(); // beyond the keep count: oldest goes
                } else {
                    to.delete();
                    from.renameTo(to);
                }
            }
        }
        File first = rotatedFile(1);
        first.delete();
        if (maxFiles == 1) {
            file.delete(); // keep only the fresh file
        } else {
            file.renameTo(first);
        }
        try {
            openLocked(false);
        } catch (IOException e) {
            failureCount++;
            // Try to keep logging somewhere: reopen in append mode.
            try {
                openLocked(true);
            } catch (IOException e2) {
                failureCount++;
            }
        }
        pruneLocked();
    }

    private File rotatedFile(int index) {
        return new File(file.getParentFile(), file.getName() + "." + index);
    }

    /**
     * Deletes oldest candidate files until the count and total-size
     * caps hold. Candidates are rotated siblings ({@code name.log.N})
     * and, for per-session files, other same-extension files in the
     * directory. The current file is never a candidate.
     */
    private void pruneLocked() {
        int maxFiles = options.getMaxFiles();
        long maxTotal = options.getMaxTotalBytes();
        if (maxFiles <= 0 && maxTotal <= 0) {
            return;
        }
        File dir = file.getAbsoluteFile().getParentFile();
        if (dir == null) {
            return;
        }
        File[] siblings = dir.listFiles();
        if (siblings == null) {
            return;
        }
        String base = file.getName();
        String extension = extensionOf(base);
        List<File> candidates = new ArrayList<>();
        long total = file.exists() ? file.length() : currentBytes;
        for (File sibling : siblings) {
            if (!sibling.isFile() || sibling.getName().equals(base)) {
                continue;
            }
            boolean rotated = isRotatedName(base, sibling.getName());
            boolean sessionSibling = pruneSiblings && extension != null
                    && sibling.getName().endsWith(extension)
                    && !isRotatedName(base, sibling.getName());
            if (rotated || sessionSibling) {
                candidates.add(sibling);
                total += sibling.length();
            }
        }
        // Oldest first: modification time, then name (session names
        // sort by start time, which breaks same-second ties).
        Collections.sort(candidates, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                int byTime = Long.compare(a.lastModified(), b.lastModified());
                return byTime != 0 ? byTime
                        : a.getName().compareTo(b.getName());
            }
        });
        int count = candidates.size() + 1;
        for (File candidate : candidates) {
            boolean overCount = maxFiles > 0 && count > maxFiles;
            boolean overTotal = maxTotal > 0 && total > maxTotal;
            if (!overCount && !overTotal) {
                break;
            }
            long length = candidate.length();
            if (candidate.delete()) {
                count--;
                total -= length;
            }
        }
    }

    private static boolean isRotatedName(String base, String name) {
        if (!name.startsWith(base + ".")) {
            return false;
        }
        String suffix = name.substring(base.length() + 1);
        if (suffix.isEmpty()) {
            return false;
        }
        for (int i = 0; i < suffix.length(); i++) {
            if (!Character.isDigit(suffix.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(dot) : null;
    }

    /** UTF-8 byte length without allocating the encoded bytes. */
    private static long utf8Length(String s) {
        long length = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                length += 1;
            } else if (c < 0x800) {
                length += 2;
            } else if (Character.isHighSurrogate(c)
                    && i + 1 < s.length()
                    && Character.isLowSurrogate(s.charAt(i + 1))) {
                length += 4;
                i++;
            } else {
                length += 3;
            }
        }
        return length;
    }
}
