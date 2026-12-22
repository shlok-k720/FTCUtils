package com.rmsftc.utils.health;

import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

/**
 * OpMode loop-time monitor: how long each loop iteration takes, the
 * number that quietly decides whether control loops and vision
 * pipelines keep up. Status comes from the <em>average</em> over a
 * rolling window (one GC spike should not fail the robot; a loop
 * that lives at 60 ms should), while the reading message and the
 * stats getters expose last/average/max/p95 for tuning.
 *
 * <p>By default the monitor measures on {@link #update(long)}: the
 * registry ticks it once per loop, so the gap between ticks <em>is</em>
 * the loop time — just register it and tick the registry. Call
 * {@link #setMeasureOnUpdate(boolean) setMeasureOnUpdate(false)} and
 * feed {@link #record(double)} yourself when the registry ticks
 * somewhere other than the loop being measured.
 */
public final class LoopMonitor implements HealthMonitor {
    /** Default rolling-window size, in loop iterations. */
    public static final int DEFAULT_WINDOW = 120;

    /** Default warning threshold: average loop time above this, millis. */
    public static final double DEFAULT_WARN_MILLIS = 25.0;

    /** Default failure threshold: average loop time above this, millis. */
    public static final double DEFAULT_FAIL_MILLIS = 50.0;

    private final String name;
    private final double warnMillis;
    private final double failMillis;
    private final double[] windowMillis;
    private int windowCount;
    private int windowIndex;
    private long totalSamples;
    private long overrunCount;
    private double lastMillis = Double.NaN;
    private long lastUpdateNanos;
    private boolean measureOnUpdate = true;

    /** Named {@code "loop"}, warning above 25 ms average, failing above 50 ms. */
    public LoopMonitor() {
        this("loop", DEFAULT_WARN_MILLIS, DEFAULT_FAIL_MILLIS);
    }

    /** Named {@code "loop"}; warn/fail on the average loop time, millis. */
    public LoopMonitor(double warnMillis, double failMillis) {
        this("loop", warnMillis, failMillis);
    }

    /** Warn when the average loop exceeds {@code warnMillis}, fail past {@code failMillis}. */
    public LoopMonitor(String name, double warnMillis, double failMillis) {
        this(name, warnMillis, failMillis, DEFAULT_WINDOW);
    }

    public LoopMonitor(String name, double warnMillis, double failMillis, int windowSize) {
        this.name = Objects.requireNonNull(name, "name");
        if (name.trim().isEmpty()) {
            throw new IllegalArgumentException("monitor name must not be blank");
        }
        if (!(warnMillis > 0 && warnMillis <= failMillis)) {
            throw new IllegalArgumentException("need 0 < warnMillis (" + warnMillis
                    + ") <= failMillis (" + failMillis + ")");
        }
        if (windowSize <= 0) {
            throw new IllegalArgumentException("windowSize must be > 0, got " + windowSize);
        }
        this.warnMillis = warnMillis;
        this.failMillis = failMillis;
        this.windowMillis = new double[windowSize];
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String category() {
        return "loop";
    }

    @Override
    public String description() {
        return "OpMode loop time (average over the last "
                + windowMillis.length + " iterations)";
    }

    /**
     * True (default): {@link #update(long)} measures the gap since
     * the previous update as one loop sample. False: only explicit
     * {@link #record(double)} calls count.
     */
    public synchronized void setMeasureOnUpdate(boolean measureOnUpdate) {
        this.measureOnUpdate = measureOnUpdate;
        this.lastUpdateNanos = 0;
    }

    public synchronized boolean isMeasureOnUpdate() {
        return measureOnUpdate;
    }

    /** Records one loop iteration's duration, in seconds. */
    public synchronized void record(double dtSeconds) {
        if (Double.isNaN(dtSeconds) || dtSeconds < 0) {
            return;
        }
        recordMillis(dtSeconds * 1000.0);
    }

    /** Records one loop iteration's duration, in nanoseconds. */
    public synchronized void recordNanos(long dtNanos) {
        if (dtNanos < 0) {
            return;
        }
        recordMillis(dtNanos / 1_000_000.0);
    }

    private void recordMillis(double millis) {
        windowMillis[windowIndex] = millis;
        windowIndex = (windowIndex + 1) % windowMillis.length;
        if (windowCount < windowMillis.length) {
            windowCount++;
        }
        totalSamples++;
        lastMillis = millis;
        if (millis > failMillis) {
            overrunCount++;
        }
    }

    @Override
    public synchronized MonitorReading update(long nowNanos) {
        if (measureOnUpdate) {
            if (lastUpdateNanos != 0 && nowNanos > lastUpdateNanos) {
                recordMillis((nowNanos - lastUpdateNanos) / 1_000_000.0);
            }
            lastUpdateNanos = nowNanos;
        }
        if (windowCount == 0) {
            return MonitorReading.unknown(name, "no loop samples yet");
        }
        double average = getAverageMillis();
        HealthStatus status = average > failMillis ? HealthStatus.FAIL
                : average > warnMillis ? HealthStatus.WARN
                : HealthStatus.PASS;
        String message = String.format(Locale.ROOT,
                "last %.1f ms, avg %.1f ms, max %.1f ms, p95 %.1f ms",
                lastMillis, average, getMaxMillis(), getP95Millis());
        return MonitorReading.of(name, status, average, "ms", message);
    }

    @Override
    public synchronized void reset() {
        windowCount = 0;
        windowIndex = 0;
        totalSamples = 0;
        overrunCount = 0;
        lastMillis = Double.NaN;
        lastUpdateNanos = 0;
    }

    /** Total samples recorded since construction/reset. */
    public synchronized long getSampleCount() {
        return totalSamples;
    }

    /** Samples slower than the fail threshold, ever. */
    public synchronized long getOverrunCount() {
        return overrunCount;
    }

    /** Most recent loop time in ms, NaN before the first sample. */
    public synchronized double getLastMillis() {
        return lastMillis;
    }

    /** Mean loop time over the rolling window, NaN when empty. */
    public synchronized double getAverageMillis() {
        if (windowCount == 0) {
            return Double.NaN;
        }
        double sum = 0;
        for (int i = 0; i < windowCount; i++) {
            sum += windowMillis[i];
        }
        return sum / windowCount;
    }

    /** Slowest loop in the rolling window, NaN when empty. */
    public synchronized double getMaxMillis() {
        if (windowCount == 0) {
            return Double.NaN;
        }
        double max = 0;
        for (int i = 0; i < windowCount; i++) {
            max = Math.max(max, windowMillis[i]);
        }
        return max;
    }

    /** 95th-percentile loop time over the window, NaN when empty. */
    public synchronized double getP95Millis() {
        if (windowCount == 0) {
            return Double.NaN;
        }
        double[] sorted = Arrays.copyOf(windowMillis, windowCount);
        Arrays.sort(sorted);
        int index = (int) Math.ceil(0.95 * windowCount) - 1;
        return sorted[Math.max(0, Math.min(index, windowCount - 1))];
    }

    public double getWarnMillis() {
        return warnMillis;
    }

    public double getFailMillis() {
        return failMillis;
    }
}
