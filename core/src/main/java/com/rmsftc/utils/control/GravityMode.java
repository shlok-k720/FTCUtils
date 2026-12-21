package com.rmsftc.utils.control;

/** How {@link PositionController}'s gravity feedforward ({@code kG}) is applied. */
public enum GravityMode {
    /** No gravity term (default). */
    NONE,
    /** Constant {@code kG} power — an elevator/lift holding against gravity. */
    CONSTANT,
    /**
     * {@code kG * cos(angle)} — a pivoting arm, strongest horizontal
     * (angle 0), zero vertical. Angle comes from the measured position
     * ({@code input * gravityAngleScale + gravityAngleOffset}, radians)
     * or an angle supplier when set.
     */
    COSINE
}
