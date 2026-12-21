package com.rmsftc.utils.health;

/**
 * One continuous health probe, ticked in the OpMode loop through a
 * {@link MonitorRegistry}: battery sagging under load, loop time
 * creeping up, a camera frame going stale, a mechanism stalled
 * against a jam. Where a {@link HealthCheck} answers "may we start?",
 * a monitor answers "are we still OK?" every iteration.
 *
 * <p>Like checks, monitors must be passive and quick — read sensors,
 * never drive hardware — because they run inside the control loop.
 * Throwing from {@link #update(long)} is safe: the registry turns it
 * into a {@code FAIL} reading and keeps ticking the rest.
 *
 * <p>Most monitors are one-liners through {@link Monitors}:
 *
 * <pre>
 * monitors.add(Monitors.batteryVoltage(() -&gt; voltage.getVoltage()));
 * monitors.add(new LoopMonitor("loop", 25, 50));
 * monitors.add(Monitors.stale("camera-frame",
 *         () -&gt; camera.lastFrameNanos(), 0.25, 1.0));
 * // in the loop:
 * monitors.updateAll();
 * </pre>
 */
public interface HealthMonitor {

    /** Unique within a {@link MonitorRegistry}, e.g. {@code "battery"}. */
    String name();

    /**
     * Samples the probe at {@code nowNanos} (the registry clock's
     * nanos; the same epoch the stale/stall monitors compare their
     * own timestamps against).
     */
    MonitorReading update(long nowNanos) throws Exception;

    /** Grouping for display, e.g. {@code "power"}, {@code "sensors"}. */
    default String category() {
        return "general";
    }

    /** One line on what this watches. */
    default String description() {
        return "";
    }

    /** Forgets accumulated state (windows, stall timers). */
    default void reset() {
    }
}
