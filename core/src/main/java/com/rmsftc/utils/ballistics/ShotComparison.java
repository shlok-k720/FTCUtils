package com.rmsftc.utils.ballistics;

import java.util.Locale;

/**
 * One shadow-mode comparison: what the solver would command, what
 * your current code is commanding, and the deltas between them.
 * Deltas are <b>solver minus current</b>: a velocity delta of
 * {@code +12 in/s} means the solver wants 12 in/s <em>more</em> than
 * you are commanding (your current shot is slower than the model).
 * Heading delta wraps to [-180, 180) degrees, so aiming at 359 vs
 * 1 degree is a 2-degree delta, not 358.
 *
 * <p>{@link #matches()} is the headline: solver feasible and every
 * compared delta inside the tolerances the {@link ShadowShooter}
 * was built with. A field the current command left {@code NaN}, or
 * a distance-only solve with no heading, is not compared and cannot
 * break a match; its delta is {@code NaN}.
 */
public final class ShotComparison {

    private final ShotSolution solution;
    private final CurrentShot current;
    private final double velocityDeltaInchesPerSecond;
    private final double angleDeltaDegrees;
    private final double headingDeltaDegrees;
    private final boolean matches;

    ShotComparison(ShotSolution solution, CurrentShot current,
                   double velocityToleranceInchesPerSecond,
                   double angleToleranceDegrees,
                   double headingToleranceDegrees) {
        this.solution = solution;
        this.current = current;
        this.velocityDeltaInchesPerSecond = delta(
                solution.commandedVelocityInchesPerSecond(),
                current.velocityInchesPerSecond());
        this.angleDeltaDegrees = delta(
                solution.commandedAngleDegrees(), current.angleDegrees());
        this.headingDeltaDegrees = Double.isNaN(solution.headingRadians())
                || Double.isNaN(current.headingRadians())
                ? Double.NaN
                : wrapDegrees(Math.toDegrees(
                        solution.headingRadians() - current.headingRadians()));
        this.matches = solution.feasible()
                && within(velocityDeltaInchesPerSecond, velocityToleranceInchesPerSecond)
                && within(angleDeltaDegrees, angleToleranceDegrees)
                && within(headingDeltaDegrees, headingToleranceDegrees);
    }

    private static double delta(double solver, double current) {
        return Double.isNaN(solver) || Double.isNaN(current)
                ? Double.NaN : solver - current;
    }

    private static boolean within(double delta, double tolerance) {
        return Double.isNaN(delta) || Math.abs(delta) <= tolerance;
    }

    static double wrapDegrees(double degrees) {
        double wrapped = degrees % 360.0;
        if (wrapped >= 180.0) {
            wrapped -= 360.0;
        } else if (wrapped < -180.0) {
            wrapped += 360.0;
        }
        return wrapped;
    }

    /** What the solver would command. */
    public ShotSolution solution() {
        return solution;
    }

    /** What your current code is commanding (unchanged, always). */
    public CurrentShot current() {
        return current;
    }

    /** Solver minus current commanded velocity, inches/sec. */
    public double velocityDeltaInchesPerSecond() {
        return velocityDeltaInchesPerSecond;
    }

    /**
     * Velocity delta as a percentage of the current command — the
     * number to eyeball for a velocity-scale calibration
     * ({@code +8%} everywhere means scale 1.08). {@code NaN} when
     * either velocity is missing or current is zero.
     */
    public double velocityDeltaPercent() {
        double currentVelocity = current.velocityInchesPerSecond();
        if (Double.isNaN(velocityDeltaInchesPerSecond) || currentVelocity == 0.0) {
            return Double.NaN;
        }
        return 100.0 * velocityDeltaInchesPerSecond / currentVelocity;
    }

    /** Solver minus current commanded angle, degrees. */
    public double angleDeltaDegrees() {
        return angleDeltaDegrees;
    }

    /** Solver minus current aim heading, degrees in [-180, 180). */
    public double headingDeltaDegrees() {
        return headingDeltaDegrees;
    }

    /** Solver feasible and every compared delta within tolerance. */
    public boolean matches() {
        return matches;
    }

    /** One-line summary, the form shadow mode logs. */
    public String summary() {
        return String.format(Locale.ROOT,
                "%s distance=%.1fin solver[v=%.1f in/s angle=%.1fdeg heading=%.1fdeg] "
                        + "current[v=%.1f in/s angle=%.1fdeg heading=%.1fdeg] "
                        + "delta[v=%+.1f in/s (%+.1f%%) angle=%+.2fdeg heading=%+.2fdeg] "
                        + "lead=%.1fin tof=%.2fs%s",
                matches ? "MATCH" : "DIFF",
                solution.distanceInches(),
                solution.commandedVelocityInchesPerSecond(),
                solution.commandedAngleDegrees(), solution.headingDegrees(),
                current.velocityInchesPerSecond(), current.angleDegrees(),
                current.headingDegrees(),
                velocityDeltaInchesPerSecond, velocityDeltaPercent(),
                angleDeltaDegrees, headingDeltaDegrees,
                solution.leadOffsetInches(), solution.timeOfFlightSeconds(),
                solution.feasible() ? "" : " infeasible=" + solution.reason());
    }

    @Override
    public String toString() {
        return "ShotComparison[" + summary() + "]";
    }
}
