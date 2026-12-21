package com.rmsftc.utils.power;

import java.util.Locale;

/**
 * Immutable snapshot of one {@link LoopProfiler} section (or the
 * whole loop): count, mean, min, max, last, and percentiles over
 * the retained sample window. All durations in milliseconds unless
 * the name says nanos.
 */
public final class SectionStats {
    private final String name;
    private final long count;
    private final double meanMillis;
    private final double minMillis;
    private final double maxMillis;
    private final double lastMillis;
    private final double p50Millis;
    private final double p95Millis;
    private final double p99Millis;
    private final double totalMillis;

    SectionStats(String name, long count, double meanMillis,
                 double minMillis, double maxMillis, double lastMillis,
                 double p50Millis, double p95Millis, double p99Millis,
                 double totalMillis) {
        this.name = name;
        this.count = count;
        this.meanMillis = meanMillis;
        this.minMillis = minMillis;
        this.maxMillis = maxMillis;
        this.lastMillis = lastMillis;
        this.p50Millis = p50Millis;
        this.p95Millis = p95Millis;
        this.p99Millis = p99Millis;
        this.totalMillis = totalMillis;
    }

    static SectionStats empty(String name) {
        return new SectionStats(name, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    public String getName() { return name; }
    /** Samples recorded since creation/reset (not just the window). */
    public long getCount() { return count; }
    public double getMeanMillis() { return meanMillis; }
    public double getMinMillis() { return minMillis; }
    public double getMaxMillis() { return maxMillis; }
    public double getLastMillis() { return lastMillis; }
    /** Median over the retained window. */
    public double getP50Millis() { return p50Millis; }
    public double getP95Millis() { return p95Millis; }
    public double getP99Millis() { return p99Millis; }
    /** Sum of all recorded durations. */
    public double getTotalMillis() { return totalMillis; }

    /** One line, e.g. {@code vision mean 3.20ms p95 5.10ms max 9.40ms n=412}. */
    public String line() {
        if (count == 0) {
            return name + " (no samples)";
        }
        return String.format(Locale.ROOT,
                "%s mean %.2fms p50 %.2fms p95 %.2fms max %.2fms last %.2fms n=%d",
                name, meanMillis, p50Millis, p95Millis, maxMillis,
                lastMillis, count);
    }

    @Override public String toString() { return line(); }
}
