package com.rmsftc.utils.control.profile;

/**
 * A trapezoidal motion profile: accelerate at the acceleration
 * limit, cruise at the velocity limit (if the move is long enough),
 * then decelerate into the goal. Velocity plotted over time looks
 * like a trapezoid (or a triangle for short moves that never reach
 * cruise speed). Acceleration steps on and off instantly — if that
 * jerkiness matters (a tall lift, a game piece that falls out), use
 * {@link SCurveProfile} instead.
 *
 * <pre>
 * MotionProfile profile = new TrapezoidProfile(
 *         ProfileConstraints.of(2000, 8000), ProfileState.atRest(0), 3000);
 * double seconds = profile.totalTimeSeconds();
 * ProfileState setpoint = profile.calculate(elapsedSeconds);
 *
 * // Kotlin:
 * // val profile = TrapezoidProfile(
 * //     ProfileConstraints.of(2000.0, 8000.0), ProfileState.atRest(0.0), 3000.0)
 * </pre>
 *
 * <p>The start may already be moving (toward the goal, away from it,
 * or too fast to stop there — see {@link MotionProfile}); the goal
 * velocity defaults to rest and may be non-zero for moves that hand
 * off into the next one.
 */
public final class TrapezoidProfile extends SegmentProfile {

    public TrapezoidProfile(ProfileConstraints constraints, ProfileState start,
                            double goalPosition) {
        this(constraints, start, goalPosition, 0.0);
    }

    public TrapezoidProfile(ProfileConstraints constraints, ProfileState start,
                            double goalPosition, double goalVelocity) {
        super(ProfileType.TRAPEZOID, constraints, start, goalPosition, goalVelocity);
    }

    /** From rest at {@code startPosition} to rest at {@code goalPosition}. */
    public static TrapezoidProfile fromRest(ProfileConstraints constraints,
                                            double startPosition, double goalPosition) {
        return new TrapezoidProfile(constraints, ProfileState.atRest(startPosition),
                goalPosition);
    }

    @Override public ProfileType getType() { return ProfileType.TRAPEZOID; }
}
