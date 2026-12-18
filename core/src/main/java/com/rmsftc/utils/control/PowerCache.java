package com.rmsftc.utils.control;

/**
 * Remembers the last power actually written to a motor, so callers can skip
 * redundant writes. Writing motor power is a bus transaction on the robot;
 * when a control loop recomputes nearly the same power every iteration,
 * most of those writes change nothing. A {@code PowerCache} answers one
 * question — "is this value different enough from the last written value
 * to be worth writing?" — and records writes the caller makes.
 *
 * <p>Rules:
 * <ul>
 *   <li>The first write always happens (nothing has been written yet, or
 *       {@link #invalidate()} was called).</li>
 *   <li>After that, a value is written only when it differs from the last
 *       written value by more than {@code epsilon} (default
 *       {@value #DEFAULT_EPSILON}).</li>
 *   <li>Exact zero bypasses epsilon: stopping always writes, even from a
 *       tiny nonzero power within epsilon of zero. (Writing zero when zero
 *       is already the last written value is still skipped — it is already
 *       stopped.)</li>
 *   <li>Non-finite values (NaN, infinities) never write and never replace
 *       the last written value: the motor holds its last good power instead
 *       of being handed a NaN.</li>
 * </ul>
 *
 * <pre>
 * PowerCache cache = new PowerCache();
 * // in the loop:
 * if (cache.shouldWrite(power)) {
 *     motor.setPower(power);
 *     cache.recordWritten(power);
 * }
 * </pre>
 *
 * <p>One cache per motor: the state is "what this motor was last told", so
 * sharing a cache between motors would suppress writes to all but one of
 * them. Not thread-safe; call it from the one loop thread that drives the
 * motor.
 */
public class PowerCache {
    /** Default write threshold: powers within 0.001 of the last write are skipped. */
    public static final double DEFAULT_EPSILON = 0.001;

    private final double epsilon;
    // NaN means "nothing written yet" (or invalidated): the next finite
    // value always writes. A real written value is never NaN, because
    // non-finite values are never recorded.
    private double lastWritten = Double.NaN;

    public PowerCache() {
        this(DEFAULT_EPSILON);
    }

    /**
     * @param epsilon write threshold; must be finite and &ge; 0. Zero means
     *                any change at all writes (exact repeats still skip).
     */
    public PowerCache(double epsilon) {
        if (!Double.isFinite(epsilon) || epsilon < 0.0) {
            throw new IllegalArgumentException(
                    "epsilon must be finite and >= 0, was " + epsilon);
        }
        this.epsilon = epsilon;
    }

    /**
     * Whether {@code value} should be written now, per the rules above.
     * Does not change any state; call {@link #recordWritten(double)} after
     * actually writing.
     */
    public boolean shouldWrite(double value) {
        if (!Double.isFinite(value)) {
            return false;
        }
        if (Double.isNaN(lastWritten)) {
            return true;
        }
        if (value == 0.0) {
            return lastWritten != 0.0;
        }
        return Math.abs(value - lastWritten) > epsilon;
    }

    /**
     * Records that {@code value} was just written. Non-finite values are
     * ignored, holding the last good value.
     */
    public void recordWritten(double value) {
        if (Double.isFinite(value)) {
            lastWritten = value;
        }
    }

    /** The last recorded written value, or NaN if nothing has been written yet. */
    public double getLastWritten() {
        return lastWritten;
    }

    /**
     * Forgets the last written value: the next finite value always writes.
     * Use after anything that may have changed the motor behind this
     * cache's back (mode/direction change, another writer, re-init).
     */
    public void invalidate() {
        lastWritten = Double.NaN;
    }

    public double getEpsilon() {
        return epsilon;
    }
}
