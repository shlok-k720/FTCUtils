package com.rmsftc.utils.control.profile;

/**
 * An S-curve (jerk-limited) motion profile: like
 * {@link TrapezoidProfile}, but acceleration itself ramps up and
 * down at the jerk limit instead of stepping instantly, so the move
 * starts and ends gently. The classic shape has seven phases —
 * jerk up, constant acceleration, jerk down, cruise, and the mirror
 * image to stop — collapsing to fewer phases on short moves that
 * never reach the acceleration or velocity limit.
 *
 * <p>Requires a finite jerk limit in the constraints:
 *
 * <pre>
 * MotionProfile profile = new SCurveProfile(
 *         ProfileConstraints.of(2000, 8000, 60000), // vel, accel, jerk (ticks)
 *         ProfileState.atRest(0), 3000);
 *
 * // Kotlin:
 * // val profile = SCurveProfile(
 * //     ProfileConstraints.of(2000.0, 8000.0, 60000.0),
 * //     ProfileState.atRest(0.0), 3000.0)
 * </pre>
 *
 * <p>Start/goal velocity handling matches {@link TrapezoidProfile};
 * acceleration starts and ends at zero.
 */
public final class SCurveProfile extends SegmentProfile {

    public SCurveProfile(ProfileConstraints constraints, ProfileState start,
                         double goalPosition) {
        this(constraints, start, goalPosition, 0.0);
    }

    public SCurveProfile(ProfileConstraints constraints, ProfileState start,
                         double goalPosition, double goalVelocity) {
        super(ProfileType.S_CURVE, constraints, start, goalPosition, goalVelocity);
    }

    /** From rest at {@code startPosition} to rest at {@code goalPosition}. */
    public static SCurveProfile fromRest(ProfileConstraints constraints,
                                         double startPosition, double goalPosition) {
        return new SCurveProfile(constraints, ProfileState.atRest(startPosition),
                goalPosition);
    }

    @Override public ProfileType getType() { return ProfileType.S_CURVE; }
}
