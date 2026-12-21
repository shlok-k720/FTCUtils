package com.rmsftc.utils.ballistics;

/**
 * Why a {@link ShotSolution} is not feasible. {@link #NONE} means it
 * is feasible. Physical reasons (the shot cannot reach, whatever the
 * mechanism) are reported before bound reasons (the shot exists but
 * your configured mechanism limits exclude it), and bound-violating
 * solutions still carry their numbers so shadow-mode logs show how
 * far out they were.
 */
public enum InfeasibilityReason {
    /** Feasible: the shot reaches and is inside every bound. */
    NONE,
    /**
     * The aim point is (nearly) at the launch point: no horizontal
     * distance to solve over. Back up.
     */
    TOO_CLOSE,
    /**
     * At the fixed launch angle, the aim line passes below the
     * target: even infinite velocity at that angle hits under it.
     * Happens close in, shooting up at a high target with a flat
     * shooter. Back up or raise the angle.
     */
    AIM_LINE_BELOW_TARGET,
    /**
     * At the fixed launch velocity, no angle reaches the target:
     * it is beyond maximum range for that speed (or too high).
     * Spin faster or move closer.
     */
    UNREACHABLE_AT_VELOCITY,
    /**
     * The moving-robot lead iteration did not settle: the robot (or
     * target) is moving so fast relative to the shot that the aim
     * point keeps running away. Slow down or shoot from rest.
     */
    LEAD_DID_NOT_CONVERGE,
    /** Required commanded velocity is below the configured minimum. */
    VELOCITY_BELOW_MINIMUM,
    /** Required commanded velocity is above the configured maximum. */
    VELOCITY_ABOVE_MAXIMUM,
    /** Required commanded angle is below the configured minimum. */
    ANGLE_BELOW_MINIMUM,
    /** Required commanded angle is above the configured maximum. */
    ANGLE_ABOVE_MAXIMUM
}
