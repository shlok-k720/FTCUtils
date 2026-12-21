package com.rmsftc.utils.ballistics;

import com.rmsftc.utils.estimation.PoseVelocity;
import com.rmsftc.utils.logger.LogLevel;
import com.rmsftc.utils.logger.LogType;
import com.rmsftc.utils.logger.Logger;
import com.rmsftc.utils.math.Pose;

import java.util.Objects;

/**
 * Shadow mode for a {@link ShooterSolver}: run the solver next to
 * your current shot code, log how far apart they are, and
 * <b>drive nothing</b>. There is no actuator, motor, or servo type
 * anywhere in this API, and {@link #passThrough} returns your
 * current command object unchanged — the strongest guarantee
 * available that shadow mode cannot move the robot. Your existing
 * code keeps aiming and spinning exactly as before; this only
 * watches and writes numbers down.
 *
 * <p>Typical loop wiring (fixed-angle shooter):
 * <pre>
 * CurrentShot current = CurrentShot.velocityAndHeading(
 *         currentCommandedInchesPerSecond, robotPose.heading());
 * shadow.observe(robotPose, robotVelocity, goalX, goalY, current);
 * // ... existing aim/spin code, untouched ...
 * </pre>
 * Or, where the command flows through one place, make the
 * no-driving property structural:
 * <pre>
 * CurrentShot toDrive = shadow.passThrough(robotPose, robotVelocity,
 *         goalX, goalY, current);
 * driveShooter(toDrive); // always == current, until you change this line
 * </pre>
 *
 * <p><b>Logging.</b> Each comparison logs one throttled line
 * ({@code "Ballistics shadow"} caption, {@link ShotComparison#summary()})
 * — INFO when solver and current match within tolerance, WARN when
 * they differ or the solver is infeasible — at most once per
 * {@code logIntervalMillis} (default 250 ms; 0 = every call). The
 * numeric deltas also go to {@link Logger#logValue} as
 * {@code ballistics/shadow/velocityDeltaInchesPerSecond},
 * {@code .../velocityDeltaPercent}, {@code .../angleDeltaDegrees},
 * {@code .../headingDeltaDegrees}, {@code .../distanceInches}, and
 * {@code .../leadOffsetInches} for CSV graphing. Disable with
 * {@code loggingEnabled(false)} to compare silently (stats still
 * accumulate).
 *
 * <p><b>Reading the result.</b> After a session,
 * {@link #stats()} says how often the solver agreed with shots you
 * already trust and how far off it was when it did not. A
 * consistent percentage velocity delta is a calibration constant
 * asking to be set ({@link ShooterConfig.Builder#velocityScale});
 * deltas that grow with distance or robot speed are the vacuum
 * model / lead showing its limits. Only when matches dominate
 * where your current shots score should the solver start driving —
 * and that switch is a code change you make, not a mode this class
 * flips.
 *
 * <p>Not thread-safe (stats accumulate); call from the OpMode loop.
 */
public final class ShadowShooter {

    private final ShooterSolver solver;
    private final double velocityToleranceInchesPerSecond;
    private final double angleToleranceDegrees;
    private final double headingToleranceDegrees;
    private final long logIntervalMillis;
    private final boolean loggingEnabled;
    private final String logKey;

    private long comparisons;
    private long matches;
    private long infeasible;
    private long velocityDeltaCount;
    private double velocityDeltaSum;
    private double velocityDeltaMax;
    private long headingDeltaCount;
    private double headingDeltaSum;
    private double headingDeltaMax;

    private ShadowShooter(Builder builder) {
        this.solver = builder.solver;
        this.velocityToleranceInchesPerSecond = builder.velocityToleranceInchesPerSecond;
        this.angleToleranceDegrees = builder.angleToleranceDegrees;
        this.headingToleranceDegrees = builder.headingToleranceDegrees;
        this.logIntervalMillis = builder.logIntervalMillis;
        this.loggingEnabled = builder.loggingEnabled;
        this.logKey = "ballistics-shadow-" + System.identityHashCode(this);
    }

    /** Shadow mode with default tolerances (5 in/s, 1 deg, 1 deg) and logging on. */
    public ShadowShooter(ShooterSolver solver) {
        this(builder(solver));
    }

    public static Builder builder(ShooterSolver solver) {
        return new Builder(solver);
    }

    public ShooterSolver solver() {
        return solver;
    }

    /**
     * Solve the pose shot, compare against {@code current}, log the
     * delta, return the comparison. Drives nothing.
     */
    public ShotComparison observe(Pose robotPose, PoseVelocity robotVelocity,
                                  double targetXInches, double targetYInches,
                                  CurrentShot current) {
        return record(solver.solve(robotPose, robotVelocity,
                targetXInches, targetYInches), current);
    }

    /** {@link #observe} with a moving target (field-frame in/s). */
    public ShotComparison observe(Pose robotPose, PoseVelocity robotVelocity,
                                  double targetXInches, double targetYInches,
                                  double targetVxInchesPerSecond,
                                  double targetVyInchesPerSecond,
                                  CurrentShot current) {
        return record(solver.solve(robotPose, robotVelocity, targetXInches,
                targetYInches, targetVxInchesPerSecond, targetVyInchesPerSecond),
                current);
    }

    /** Distance-only comparison (bench/table): no heading, no lead. */
    public ShotComparison observeDistance(double distanceInches, CurrentShot current) {
        return record(solver.solveForVelocity(distanceInches), current);
    }

    /** Compare an already-solved shot (e.g. fixed-velocity angle solve). */
    public ShotComparison observe(ShotSolution solution, CurrentShot current) {
        Objects.requireNonNull(solution, "solution");
        return record(solution, current);
    }

    /**
     * Observe, then return {@code current} itself — the command to
     * drive is exactly what your existing code produced. Use this
     * where the command flows through one place so "shadow mode
     * drives nothing" is visible in the wiring, not just promised.
     */
    public CurrentShot passThrough(Pose robotPose, PoseVelocity robotVelocity,
                                   double targetXInches, double targetYInches,
                                   CurrentShot current) {
        observe(robotPose, robotVelocity, targetXInches, targetYInches, current);
        return current;
    }

    /** The most recent comparison is not retained; see {@link #stats()}. */
    public ShadowStats stats() {
        return new ShadowStats(comparisons, matches, infeasible,
                velocityDeltaCount == 0 ? Double.NaN
                        : velocityDeltaSum / velocityDeltaCount,
                velocityDeltaCount == 0 ? Double.NaN : velocityDeltaMax,
                headingDeltaCount == 0 ? Double.NaN
                        : headingDeltaSum / headingDeltaCount,
                headingDeltaCount == 0 ? Double.NaN : headingDeltaMax);
    }

    public void resetStats() {
        comparisons = 0;
        matches = 0;
        infeasible = 0;
        velocityDeltaCount = 0;
        velocityDeltaSum = 0.0;
        velocityDeltaMax = 0.0;
        headingDeltaCount = 0;
        headingDeltaSum = 0.0;
        headingDeltaMax = 0.0;
    }

    private ShotComparison record(ShotSolution solution, CurrentShot current) {
        Objects.requireNonNull(current, "current");
        ShotComparison comparison = new ShotComparison(solution, current,
                velocityToleranceInchesPerSecond, angleToleranceDegrees,
                headingToleranceDegrees);
        comparisons++;
        if (comparison.matches()) {
            matches++;
        }
        if (!solution.feasible()) {
            infeasible++;
        }
        double velocityDelta = comparison.velocityDeltaInchesPerSecond();
        if (!Double.isNaN(velocityDelta)) {
            velocityDeltaCount++;
            velocityDeltaSum += Math.abs(velocityDelta);
            velocityDeltaMax = Math.max(velocityDeltaMax, Math.abs(velocityDelta));
        }
        double headingDelta = comparison.headingDeltaDegrees();
        if (!Double.isNaN(headingDelta)) {
            headingDeltaCount++;
            headingDeltaSum += Math.abs(headingDelta);
            headingDeltaMax = Math.max(headingDeltaMax, Math.abs(headingDelta));
        }
        if (loggingEnabled) {
            log(comparison);
        }
        return comparison;
    }

    private void log(ShotComparison comparison) {
        // Lazy supplier: the summary string is only built when the
        // throttle actually delivers the line. Separate keys so a
        // MATCH line cannot throttle away the first DIFF after it.
        Logger.logEvery(LogType.UTILITY,
                comparison.matches() ? LogLevel.INFO : LogLevel.WARN,
                logKey + (comparison.matches() ? "-match" : "-diff"),
                logIntervalMillis, "Ballistics shadow",
                comparison::summary);
        logValue("ballistics/shadow/velocityDeltaInchesPerSecond",
                comparison.velocityDeltaInchesPerSecond());
        logValue("ballistics/shadow/velocityDeltaPercent",
                comparison.velocityDeltaPercent());
        logValue("ballistics/shadow/angleDeltaDegrees",
                comparison.angleDeltaDegrees());
        logValue("ballistics/shadow/headingDeltaDegrees",
                comparison.headingDeltaDegrees());
        logValue("ballistics/shadow/distanceInches",
                comparison.solution().distanceInches());
        logValue("ballistics/shadow/leadOffsetInches",
                comparison.solution().leadOffsetInches());
    }

    private static void logValue(String name, double value) {
        if (!Double.isNaN(value)) {
            Logger.logValue(name, value);
        }
    }

    public static final class Builder {
        private final ShooterSolver solver;
        private double velocityToleranceInchesPerSecond = 5.0;
        private double angleToleranceDegrees = 1.0;
        private double headingToleranceDegrees = 1.0;
        private long logIntervalMillis = 250;
        private boolean loggingEnabled = true;

        private Builder(ShooterSolver solver) {
            this.solver = Objects.requireNonNull(solver, "solver");
        }

        /** Velocity delta at or below this counts as agreement, inches/sec. */
        public Builder velocityToleranceInchesPerSecond(double tolerance) {
            this.velocityToleranceInchesPerSecond = requireTolerance(
                    tolerance, "velocityToleranceInchesPerSecond");
            return this;
        }

        public Builder angleToleranceDegrees(double tolerance) {
            this.angleToleranceDegrees = requireTolerance(
                    tolerance, "angleToleranceDegrees");
            return this;
        }

        public Builder headingToleranceDegrees(double tolerance) {
            this.headingToleranceDegrees = requireTolerance(
                    tolerance, "headingToleranceDegrees");
            return this;
        }

        /** Minimum milliseconds between log lines; 0 logs every comparison. */
        public Builder logIntervalMillis(long millis) {
            if (millis < 0) {
                throw new IllegalArgumentException(
                        "logIntervalMillis must be >= 0, was " + millis);
            }
            this.logIntervalMillis = millis;
            return this;
        }

        /** False compares and accumulates stats without logging anything. */
        public Builder loggingEnabled(boolean enabled) {
            this.loggingEnabled = enabled;
            return this;
        }

        public ShadowShooter build() {
            return new ShadowShooter(this);
        }

        private static double requireTolerance(double tolerance, String what) {
            if (!Double.isFinite(tolerance) || tolerance < 0.0) {
                throw new IllegalArgumentException(
                        what + " must be finite and >= 0, was " + tolerance);
            }
            return tolerance;
        }
    }
}
