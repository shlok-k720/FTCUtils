package com.rmsftc.utils.ballistics;

import com.rmsftc.utils.estimation.PoseVelocity;
import com.rmsftc.utils.math.Pose;
import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.DistanceUnit;

/**
 * Solves shooter shots: given where the robot and target are (and
 * how fast both are moving), how fast and at what angle/heading to
 * launch. {@link ProjectileShooterSolver} is the vacuum-physics
 * implementation; the interface exists so shadow mode can compare
 * any solver — including, later, a drag-aware or lookup-table one —
 * against your current shot code through the same calls.
 *
 * <p>Two families of calls:
 * <ul>
 *   <li><b>Distance-only</b> ({@code solveForVelocity(distance)},
 *       {@code solveForAngle(distance, velocity)}): bench/table
 *       work, no pose, no lead. Heading and aim point come back
 *       {@code NaN}.</li>
 *   <li><b>Pose</b> ({@code solve(robotPose, robotVelocity, targetX,
 *       targetY)}): the loop call. Applies the launch offset,
 *       moving-robot lead (and moving-target lead in the longer
 *       overload), and returns the heading to point the robot at.</li>
 * </ul>
 *
 * <p>Physically impossible or out-of-bounds shots return an
 * infeasible {@link ShotSolution} with a typed reason; they do not
 * throw, because a robot loop must keep running. Programming errors
 * (NaN, negative distance, non-positive velocity) throw
 * {@link IllegalArgumentException}.
 */
public interface ShooterSolver {

    /** The tuning this solver was built with. */
    ShooterConfig config();

    /**
     * Fixed-angle solve: velocity needed to reach a target
     * {@code distanceInches} away horizontally, at the config's
     * fixed launch angle. The no-hood shooter call.
     */
    ShotSolution solveForVelocity(double distanceInches);

    /** Fixed-angle solve at an explicit angle, degrees above horizontal. */
    ShotSolution solveForVelocity(double distanceInches, double launchAngleDegrees);

    /** Typed-unit form of {@link #solveForVelocity(double)}. */
    default ShotSolution solveForVelocity(NumericalValue<DistanceUnit> distance) {
        return solveForVelocity(distance.convertTo(DistanceUnit.INCH).getValue());
    }

    /**
     * Fixed-velocity solve: launch angle needed to reach a target
     * {@code distanceInches} away at exit velocity
     * {@code exitVelocityInchesPerSecond}, choosing the {@link Arc}.
     * The adjustable-hood call. Note the velocity here is the
     * physics exit velocity; the returned commanded velocity applies
     * the config scale on top.
     */
    ShotSolution solveForAngle(double distanceInches,
                               double exitVelocityInchesPerSecond, Arc arc);

    /** {@link #solveForAngle(double, double, Arc)} with {@link Arc#LOW}. */
    default ShotSolution solveForAngle(double distanceInches,
                                       double exitVelocityInchesPerSecond) {
        return solveForAngle(distanceInches, exitVelocityInchesPerSecond, Arc.LOW);
    }

    /**
     * The loop call, fixed angle: solve from the robot's pose and
     * field-frame velocity to a stationary target, with lead. Pass
     * {@link PoseVelocity#zero()} when stationary (or when you do not
     * trust the velocity estimate yet — shadow mode will show what
     * lead would have changed).
     */
    ShotSolution solve(Pose robotPose, PoseVelocity robotVelocity,
                       double targetXInches, double targetYInches);

    /**
     * {@link #solve(Pose, PoseVelocity, double, double)} with a
     * moving target: target velocity in field-frame inches/sec.
     * Lead accounts for both motions.
     */
    ShotSolution solve(Pose robotPose, PoseVelocity robotVelocity,
                       double targetXInches, double targetYInches,
                       double targetVxInchesPerSecond,
                       double targetVyInchesPerSecond);

    /**
     * Pose solve at a fixed exit velocity, solving for angle and
     * heading with lead. The adjustable-hood loop call.
     */
    ShotSolution solveForAngle(Pose robotPose, PoseVelocity robotVelocity,
                               double targetXInches, double targetYInches,
                               double exitVelocityInchesPerSecond, Arc arc);
}
