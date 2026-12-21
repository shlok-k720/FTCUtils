package com.rmsftc.utils.ballistics;

import java.util.Locale;

/**
 * What your existing shot code is commanding right now, in the
 * solver's terms: commanded velocity (inches/sec, the same
 * commanded-equivalent the config's velocity scale produces),
 * commanded launch angle (degrees), and the heading the robot is
 * aiming at (radians, field frame). Shadow mode compares the solver
 * against this; it never modifies it.
 *
 * <p>Any field may be {@code NaN} for "not commanded / not compared"
 * — a fixed shooter, for example, may only compare velocity and
 * heading, or only velocity. NaN fields are excluded from deltas
 * and from the match check.
 *
 * <p>Converting a flywheel command to commanded inches/sec is your
 * robot's business (wheel circumference, gearing, efficiency), but
 * it must be the <em>same</em> conversion the config's velocity
 * scale assumes, or the shadow delta just measures your unit
 * mismatch. The examples show one way.
 */
public final class CurrentShot {

    private final double velocityInchesPerSecond;
    private final double angleDegrees;
    private final double headingRadians;

    private CurrentShot(double velocityInchesPerSecond, double angleDegrees,
                        double headingRadians) {
        this.velocityInchesPerSecond = velocityInchesPerSecond;
        this.angleDegrees = angleDegrees;
        this.headingRadians = headingRadians;
    }

    /** A full current command: velocity, angle, and aim heading. */
    public static CurrentShot of(double velocityInchesPerSecond, double angleDegrees,
                                 double headingRadians) {
        return new CurrentShot(velocityInchesPerSecond, angleDegrees, headingRadians);
    }

    /** Velocity and heading only (fixed-angle shooter). */
    public static CurrentShot velocityAndHeading(double velocityInchesPerSecond,
                                                 double headingRadians) {
        return new CurrentShot(velocityInchesPerSecond, Double.NaN, headingRadians);
    }

    /** Velocity only (bench comparison, no aiming involved). */
    public static CurrentShot velocityOnly(double velocityInchesPerSecond) {
        return new CurrentShot(velocityInchesPerSecond, Double.NaN, Double.NaN);
    }

    public double velocityInchesPerSecond() {
        return velocityInchesPerSecond;
    }

    public double angleDegrees() {
        return angleDegrees;
    }

    public double headingRadians() {
        return headingRadians;
    }

    public double headingDegrees() {
        return Math.toDegrees(headingRadians);
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT,
                "CurrentShot[velocity=%.1f in/s, angle=%.1f deg, heading=%.1f deg]",
                velocityInchesPerSecond, angleDegrees, headingDegrees());
    }
}
