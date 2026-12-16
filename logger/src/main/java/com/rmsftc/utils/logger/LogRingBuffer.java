package com.rmsftc.utils.logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * A bounded in-memory history of recent log events — the flight
 * recorder. {@link Logger} can keep one
 * ({@link Logger#enableRingBuffer(int)}) capturing events
 * <em>before</em> type/level filtering, so the verbose DEBUG lines
 * that were kept off telemetry are still there when something breaks:
 * on an ERROR (with {@link Logger#setRingBufferAutoDump(boolean)}),
 * on a crash ({@link CrashCapture}), or on demand
 * ({@link Logger#dumpRingBuffer()}), the buffered lines are dumped to
 * the sinks — the file gets the full run-up to the failure, telemetry
 * just sees the latest line under one caption.
 *
 * <p>Capacity is fixed (default {@link Logger#DEFAULT_RING_BUFFER_CAPACITY},
 * 500 lines); when full, the oldest line is evicted. It can also be
 * used standalone as a {@link LogSystem} sink, in which case it only
 * sees delivered (post-filter) events.
 */
public final class LogRingBuffer implements LogSystem {
    private final int capacity;
    private final Deque<Entry> entries = new ArrayDeque<>();
    private long nextSequence;
    private long lastDumpedSequence = -1;

    public LogRingBuffer(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity < 1");
        }
        this.capacity = capacity;
    }

    /** One buffered event. */
    public static final class Entry {
        private final long sequence;
        private final LogType type;
        private final LogLevel level;
        private final String caption;
        private final String data;
        private final double timeStampMs;

        Entry(long sequence, LogType type, LogLevel level, String caption,
              String data, double timeStampMs) {
            this.sequence = sequence;
            this.type = type;
            this.level = level;
            this.caption = caption;
            this.data = data;
            this.timeStampMs = timeStampMs;
        }

        /** Monotonic per-buffer sequence number, from 0. */
        public long getSequence() {
            return sequence;
        }

        public LogType getType() {
            return type;
        }

        public LogLevel getLevel() {
            return level;
        }

        public String getCaption() {
            return caption;
        }

        public String getData() {
            return data;
        }

        public double getTimeStampMs() {
            return timeStampMs;
        }

        /** The file-sink line form of this event. */
        public String toLine() {
            return LogFormat.format(type, level, caption, data, timeStampMs);
        }
    }

    public int getCapacity() {
        return capacity;
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized void clear() {
        entries.clear();
    }

    /** Records an event, evicting the oldest when full. */
    /** Returns the entry's sequence number. */
    public synchronized long record(LogType type, LogLevel level,
                                    String caption, String data,
                                    double timeStampMs) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(caption, "caption");
        Objects.requireNonNull(data, "data");
        long sequence = nextSequence++;
        entries.addLast(new Entry(sequence, type, level, caption,
                data, timeStampMs));
        while (entries.size() > capacity) {
            entries.pollFirst();
        }
        return sequence;
    }

    @Override
    public void log(String caption, String data, double timeStampMs) {
        record(LogType.UTILITY, LogLevel.INFO, caption, data, timeStampMs);
    }

    @Override
    public void log(LogType type, LogLevel level, String caption,
                    String data, double timeStampMs) {
        record(type, level, caption, data, timeStampMs);
    }

    /** All buffered entries, oldest first (a copy). */
    public synchronized List<Entry> entries() {
        return new ArrayList<>(entries);
    }

    /** All buffered lines in file-sink format, oldest first. */
    public synchronized List<String> lines() {
        List<String> lines = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            lines.add(entry.toLine());
        }
        return lines;
    }

    /** The newest {@code maxLines} lines, oldest first. */
    public synchronized List<String> lastLines(int maxLines) {
        List<String> all = lines();
        if (maxLines < 0 || all.size() <= maxLines) {
            return all;
        }
        return new ArrayList<>(all.subList(all.size() - maxLines, all.size()));
    }

    /**
     * Entries not yet returned by a previous dump, marking them
     * dumped — so a second ERROR does not re-dump the same run-up.
     * Used by {@link Logger}'s dump-on-error and crash paths.
     */
    /** Marks {@code sequence} (and everything before it) as dumped. */
    synchronized void markDumped(long sequence) {
        if (sequence > lastDumpedSequence) {
            lastDumpedSequence = sequence;
        }
    }

    synchronized List<Entry> drainUndumped() {
        List<Entry> undumped = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.sequence > lastDumpedSequence) {
                undumped.add(entry);
            }
        }
        if (!undumped.isEmpty()) {
            lastDumpedSequence =
                    undumped.get(undumped.size() - 1).sequence;
        }
        return undumped;
    }
}
