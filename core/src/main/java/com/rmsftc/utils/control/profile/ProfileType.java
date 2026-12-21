package com.rmsftc.utils.control.profile;

/**
 * Which shape of motion profile to plan. A typed label (not a string)
 * so a dashboard/config setting can switch shapes without typos.
 */
public enum ProfileType {
    /** Accelerate at the limit, cruise, decelerate. Ignores any jerk limit. */
    TRAPEZOID,
    /** Jerk-limited: acceleration ramps smoothly. Needs a finite jerk limit. */
    S_CURVE;

    /** Plans a profile of this shape from {@code start} to rest at {@code goalPosition}. */
    public MotionProfile create(ProfileConstraints constraints, ProfileState start,
                                double goalPosition) {
        return create(constraints, start, goalPosition, 0.0);
    }

    /** Plans a profile of this shape ending at {@code goalPosition} moving at {@code goalVelocity}. */
    public MotionProfile create(ProfileConstraints constraints, ProfileState start,
                                double goalPosition, double goalVelocity) {
        switch (this) {
            case S_CURVE:
                return new SCurveProfile(constraints, start, goalPosition, goalVelocity);
            case TRAPEZOID:
            default:
                return new TrapezoidProfile(constraints, start, goalPosition, goalVelocity);
        }
    }
}
