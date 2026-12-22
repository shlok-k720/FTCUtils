package com.rmsftc.utils.power;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.logger.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Times the pieces of your loop so "the loop is slow" becomes
 * "vision is 6 ms of the 14 ms loop". Named sections plus whole-loop
 * period tracking, with mean/p50/p95/p99/max per section over a
 * retained sample window.
 *
 * <pre>
 * LoopProfiler profiler = new LoopProfiler();
 * profiler.setLoopBudgetMillis(20);          // overrun threshold
 *
 * // in the loop:
 * profiler.loopStart();
 * profiler.measure("drive", () -&gt; drive.update());
 * try (LoopProfiler.Scope ignored = profiler.scope("vision")) {
 *     vision.update();
 * }
 * profiler.loopEnd();
 * telemetry.addLine(profiler.summary());
 * // Loop 71.4Hz mean 14.0ms p95 18.2ms max 31.0ms overruns 3 | worst: vision mean 6.10ms ...
 * </pre>
 *
 * <p>Sections may nest ({@code scope} inside {@code measure});
 * overlapping sections each count their full span, so section means
 * can sum to more than the loop period when nested — read the
 * outermost level for a budget breakdown. {@link #begin}/
 * {@link #end} pairs must match by name; an unmatched {@code end}
 * is logged and ignored rather than crashing the loop.
 *
 * <p>Overhead is a couple of clock reads and array writes per
 * section — cheap enough to leave on in matches, which is the
 * point. Thread-safe (the dashboard reads snapshots while the loop
 * writes), though sections are normally timed on the loop thread.
 */
public final class LoopProfiler {
    /** Samples retained per section for percentiles. */
    public static final int DEFAULT_WINDOW_SIZE = 256;
    /** Section name used for whole-loop period statistics. */
    public static final String LOOP_SECTION = "loop";

    private final Clock clock;
    private final int windowSize;
    private final Map<String, Accumulator> sections = new LinkedHashMap<>();
    private final Accumulator loopPeriod;
    private final Map<String, Long> openSections = new LinkedHashMap<>();
    private long loopStartNanos = -1;
    private long lastLoopStartNanos = -1;
    private double loopBudgetMillis;
    private long overrunCount;
    private long loopCount;

    public LoopProfiler() {
        this(null, DEFAULT_WINDOW_SIZE);
    }

    /** {@code clock == null} uses the shared core clock. */
    public LoopProfiler(Clock clock) {
        this(clock, DEFAULT_WINDOW_SIZE);
    }

    /** Shared clock, with a loop overrun budget in milliseconds. */
    public LoopProfiler(double loopBudgetMillis) {
        this(null, DEFAULT_WINDOW_SIZE);
        setLoopBudgetMillis(loopBudgetMillis);
    }

    public LoopProfiler(Clock clock, int windowSize) {
        if (windowSize < 8) {
            throw new IllegalArgumentException("windowSize must be >= 8");
        }
        this.clock = clock;
        this.windowSize = windowSize;
        this.loopPeriod = new Accumulator(windowSize);
    }

    /** A timed span; close it (try-with-resources) to record. */
    public final class Scope implements AutoCloseable {
        private final String name;
        private final long startNanos;
        private boolean closed;

        private Scope(String name, long startNanos) {
            this.name = name;
            this.startNanos = startNanos;
        }

        @Override public void close() {
            if (!closed) {
                closed = true;
                record(name, nowNanos() - startNanos);
            }
        }
    }

    /** Starts timing {@code name}; close the returned scope to record. */
    public Scope scope(String name) {
        requireName(name);
        return new Scope(name, nowNanos());
    }

    /** Times {@code body} as section {@code name}. Exceptions propagate. */
    public void measure(String name, Runnable body) {
        Objects.requireNonNull(body, "body");
        try (Scope ignored = scope(name)) {
            body.run();
        }
    }

    /** Times {@code body} as section {@code name}, returning its value. */
    public <T> T measure(String name, Supplier<T> body) {
        Objects.requireNonNull(body, "body");
        try (Scope ignored = scope(name)) {
            return body.get();
        }
    }

    /**
     * Manual pairing for code that cannot use a scope. Beginning a
     * section that is already open restarts its start time (and is
     * logged) — prefer {@link #scope} for nesting.
     */
    public void begin(String name) {
        requireName(name);
        synchronized (this) {
            if (openSections.put(name, nowNanos()) != null) {
                Logger.warn("LoopProfiler",
                        "section '" + name + "' begun twice; restarting it");
            }
        }
    }

    /** Ends a section begun with {@link #begin}. */
    public void end(String name) {
        requireName(name);
        Long start;
        synchronized (this) {
            start = openSections.remove(name);
        }
        if (start == null) {
            Logger.warn("LoopProfiler",
                    "end('" + name + "') without begin; ignored");
            return;
        }
        record(name, nowNanos() - start);
    }

    /** Records a duration measured elsewhere (e.g. from a log). */
    public void recordMillis(String name, double millis) {
        requireName(name);
        if (!Double.isFinite(millis) || millis < 0) {
            Logger.warn("LoopProfiler", "ignoring invalid duration "
                    + millis + "ms for '" + name + "'");
            return;
        }
        record(name, (long) (millis * 1_000_000L));
    }

    private void record(String name, long durationNanos) {
        synchronized (this) {
            accumulator(name).add(Math.max(0, durationNanos));
        }
    }

    private Accumulator accumulator(String name) {
        Accumulator acc = sections.get(name);
        if (acc == null) {
            acc = new Accumulator(windowSize);
            sections.put(name, acc);
        }
        return acc;
    }

    /**
     * Marks the top of a loop iteration. The period since the
     * previous {@code loopStart} is recorded as loop time, so call
     * this exactly once per iteration (or use {@link #loopEnd} and
     * let the next start close the period — see below).
     */
    public void loopStart() {
        long now = nowNanos();
        synchronized (this) {
            if (lastLoopStartNanos >= 0) {
                recordLoopPeriod(now - lastLoopStartNanos);
            }
            lastLoopStartNanos = now;
            loopStartNanos = now;
        }
    }

    /**
     * Marks the end of the loop body. Only used for
     * {@link #getLastLoopBodyMillis()} — the loop <em>period</em>
     * (what Hz means) is start-to-start via {@link #loopStart}.
     */
    public void loopEnd() {
        synchronized (this) {
            if (loopStartNanos >= 0) {
                lastLoopBodyNanos = nowNanos() - loopStartNanos;
                loopStartNanos = -1;
            }
        }
    }

    private long lastLoopBodyNanos = -1;

    /** Records one loop period directly (tests, replayed logs). */
    public void recordLoopMillis(double millis) {
        if (!Double.isFinite(millis) || millis < 0) {
            return;
        }
        synchronized (this) {
            recordLoopPeriod((long) (millis * 1_000_000L));
        }
    }

    private void recordLoopPeriod(long periodNanos) {
        loopPeriod.add(Math.max(0, periodNanos));
        loopCount++;
        if (loopBudgetMillis > 0
                && periodNanos / 1e6 > loopBudgetMillis) {
            overrunCount++;
        }
    }

    /** Loop period above this counts as an overrun; 0 disables. */
    public synchronized void setLoopBudgetMillis(double millis) {
        if (!(millis >= 0) || !Double.isFinite(millis)) {
            throw new IllegalArgumentException(
                    "loopBudgetMillis must be >= 0");
        }
        this.loopBudgetMillis = millis;
    }

    public synchronized double getLoopBudgetMillis() {
        return loopBudgetMillis;
    }

    /** Chainable {@link #setLoopBudgetMillis}. */
    public LoopProfiler withLoopBudgetMillis(double millis) {
        setLoopBudgetMillis(millis);
        return this;
    }

    public synchronized long getLoopCount() { return loopCount; }
    public synchronized long getOverrunCount() { return overrunCount; }

    /** Whole-loop period statistics (name {@value #LOOP_SECTION}). */
    public synchronized SectionStats getLoopStats() {
        return loopPeriod.snapshot(LOOP_SECTION);
    }

    /** Mean loop rate in Hz; 0 before two loop starts. */
    public synchronized double getLoopHz() {
        double mean = loopPeriod.meanMillis();
        return mean > 0 ? 1000.0 / mean : 0;
    }

    /** Last loop body duration (start to {@link #loopEnd}), ms. */
    public synchronized double getLastLoopBodyMillis() {
        return lastLoopBodyNanos < 0 ? 0 : lastLoopBodyNanos / 1e6;
    }

    /** Statistics for one section (empty stats if never recorded). */
    public synchronized SectionStats getSection(String name) {
        Accumulator acc = sections.get(name);
        return acc == null ? SectionStats.empty(name)
                : acc.snapshot(name);
    }

    public synchronized boolean hasSection(String name) {
        return sections.containsKey(name);
    }

    public synchronized List<String> getSectionNames() {
        return new ArrayList<>(sections.keySet());
    }

    /**
     * Every section's snapshot, slowest mean first — the order you
     * want when hunting loop time.
     */
    public synchronized List<SectionStats> snapshot() {
        List<SectionStats> out = new ArrayList<>();
        for (Map.Entry<String, Accumulator> e : sections.entrySet()) {
            out.add(e.getValue().snapshot(e.getKey()));
        }
        Collections.sort(out, (a, b) ->
                Double.compare(b.getMeanMillis(), a.getMeanMillis()));
        return out;
    }

    /** Slowest section by mean, or {@code null} if none recorded. */
    public synchronized SectionStats worstSection() {
        List<SectionStats> snap = snapshot();
        return snap.isEmpty() ? null : snap.get(0);
    }

    /** One telemetry line: loop rate/period, overruns, worst section. */
    public synchronized String summary() {
        SectionStats loop = getLoopStats();
        StringBuilder out = new StringBuilder();
        if (loop.getCount() == 0) {
            out.append("Loop: no samples yet");
        } else {
            out.append(String.format(Locale.ROOT,
                    "Loop %.1fHz mean %.2fms p95 %.2fms max %.2fms n=%d",
                    getLoopHz(), loop.getMeanMillis(),
                    loop.getP95Millis(), loop.getMaxMillis(),
                    loop.getCount()));
            if (loopBudgetMillis > 0) {
                out.append(String.format(Locale.ROOT,
                        " overruns %d (>%.0fms)",
                        overrunCount, loopBudgetMillis));
            }
        }
        SectionStats worst = worstSection();
        if (worst != null && worst.getCount() > 0) {
            out.append(" | worst: ").append(worst.line());
        }
        return out.toString();
    }

    /** Clears all sections, loop statistics, and open sections. */
    public synchronized void reset() {
        sections.clear();
        openSections.clear();
        loopPeriod.reset();
        loopStartNanos = -1;
        lastLoopStartNanos = -1;
        lastLoopBodyNanos = -1;
        overrunCount = 0;
        loopCount = 0;
    }

    private long nowNanos() {
        Clock c = clock != null ? clock : Clock.getInstance();
        return c.nowNanos();
    }

    private static void requireName(String name) {
        Objects.requireNonNull(name, "name");
        if (name.trim().isEmpty()) {
            throw new IllegalArgumentException("name must not be blank");
        }
    }

    /** Running stats + ring window for percentiles. */
    private static final class Accumulator {
        private final long[] window;
        private int windowCount;
        private int windowIndex;
        private long count;
        private long totalNanos;
        private long minNanos = Long.MAX_VALUE;
        private long maxNanos;
        private long lastNanos;

        Accumulator(int windowSize) {
            this.window = new long[windowSize];
        }

        void add(long nanos) {
            count++;
            totalNanos += nanos;
            minNanos = Math.min(minNanos, nanos);
            maxNanos = Math.max(maxNanos, nanos);
            lastNanos = nanos;
            window[windowIndex] = nanos;
            windowIndex = (windowIndex + 1) % window.length;
            if (windowCount < window.length) {
                windowCount++;
            }
        }

        double meanMillis() {
            return count == 0 ? 0 : totalNanos / 1e6 / count;
        }

        SectionStats snapshot(String name) {
            if (count == 0) {
                return SectionStats.empty(name);
            }
            long[] sorted = Arrays.copyOf(window, windowCount);
            Arrays.sort(sorted);
            return new SectionStats(name, count, meanMillis(),
                    minNanos / 1e6, maxNanos / 1e6, lastNanos / 1e6,
                    percentile(sorted, 0.50) / 1e6,
                    percentile(sorted, 0.95) / 1e6,
                    percentile(sorted, 0.99) / 1e6,
                    totalNanos / 1e6);
        }

        private static double percentile(long[] sorted, double q) {
            if (sorted.length == 1) {
                return sorted[0];
            }
            double pos = q * (sorted.length - 1);
            int lo = (int) Math.floor(pos);
            int hi = Math.min(lo + 1, sorted.length - 1);
            return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo);
        }

        void reset() {
            windowCount = 0;
            windowIndex = 0;
            count = 0;
            totalNanos = 0;
            minNanos = Long.MAX_VALUE;
            maxNanos = 0;
            lastNanos = 0;
        }
    }
}
