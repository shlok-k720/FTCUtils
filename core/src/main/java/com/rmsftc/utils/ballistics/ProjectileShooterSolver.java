package com.rmsftc.utils.ballistics;

import com.rmsftc.utils.estimation.PoseVelocity;
import com.rmsftc.utils.math.Pose;

import java.util.Objects;

/**
 * Vacuum projectile solver: gravity only, no drag or spin. See the
 * package docs for what that leaves out and how shadow mode +
 * {@link ShooterConfig}'s calibration scale/offset absorb it.
 *
 * <p>Fixed-angle math, with horizontal distance {@code d}, height
 * rise {@code h}, launch angle {@code t}, gravity {@code g}: the
 * trajectory {@code y = d*tan(t) - g*d^2 / (2*v^2*cos(t)^2)} set
 * equal to {@code h} gives
 * {@code v = sqrt(g*d^2 / (2*cos(t)^2 * (d*tan(t) - h)))}. When
 * {@code d*tan(t) <= h} the aim line itself passes under the target
 * and no velocity at that angle reaches — reported as
 * {@link InfeasibilityReason#AIM_LINE_BELOW_TARGET}, not a huge
 * velocity.
 *
 * <p>Fixed-velocity math inverts the same trajectory:
 * {@code tan(t) = (v^2 +/- sqrt(v^4 - g*(g*d^2 + 2*h*v^2))) / (g*d)},
 * minus for {@link Arc#LOW}, plus for {@link Arc#HIGH}; a negative
 * discriminant is {@link InfeasibilityReason#UNREACHABLE_AT_VELOCITY}.
 *
 * <p>Moving lead iterates the virtual target
 * {@code aim = target + (targetVelocity - launchVelocity) * timeOfFlight}
 * until the time of flight stops changing (the launch point's
 * velocity includes the swing from robot rotation about the launch
 * offset, and the offset itself is placed at the solved heading,
 * where it will be when the robot has turned to aim). Iteration is
 * capped; a robot moving fast enough that the aim point runs away
 * returns {@link InfeasibilityReason#LEAD_DID_NOT_CONVERGE} instead
 * of looping forever in your OpMode.
 *
 * <p>Stateless and thread-safe: one solver can be shared.
 */
public final class ProjectileShooterSolver implements ShooterSolver {

    private static final int MAX_LEAD_ITERATIONS = 25;
    private static final double LEAD_TOLERANCE_SECONDS = 1e-9;
    private static final double MIN_DISTANCE_INCHES = 1e-9;

    private final ShooterConfig config;

    public ProjectileShooterSolver(ShooterConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    /** A solver with {@link ShooterConfig#defaults()}. */
    public ProjectileShooterSolver() {
        this(ShooterConfig.defaults());
    }

    @Override
    public ShooterConfig config() {
        return config;
    }

    @Override
    public ShotSolution solveForVelocity(double distanceInches) {
        return solveForVelocity(distanceInches, config.fixedLaunchAngleDegrees());
    }

    @Override
    public ShotSolution solveForVelocity(double distanceInches,
                                         double launchAngleDegrees) {
        requireDistance(distanceInches);
        if (!Double.isFinite(launchAngleDegrees)
                || launchAngleDegrees <= 0.0 || launchAngleDegrees >= 90.0) {
            throw new IllegalArgumentException(
                    "launchAngleDegrees must be in (0, 90), was " + launchAngleDegrees);
        }
        return stationary(distanceInches, launchAngleDegrees, Double.NaN, null,
                Double.NaN, Double.NaN, Double.NaN, Double.NaN);
    }

    @Override
    public ShotSolution solveForAngle(double distanceInches,
                                      double exitVelocityInchesPerSecond, Arc arc) {
        requireDistance(distanceInches);
        requireVelocity(exitVelocityInchesPerSecond);
        Objects.requireNonNull(arc, "arc");
        return stationary(distanceInches, Double.NaN, exitVelocityInchesPerSecond,
                arc, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
    }

    @Override
    public ShotSolution solve(Pose robotPose, PoseVelocity robotVelocity,
                              double targetXInches, double targetYInches) {
        return solve(robotPose, robotVelocity, targetXInches, targetYInches, 0.0, 0.0);
    }

    @Override
    public ShotSolution solve(Pose robotPose, PoseVelocity robotVelocity,
                              double targetXInches, double targetYInches,
                              double targetVxInchesPerSecond,
                              double targetVyInchesPerSecond) {
        return solveMoving(robotPose, robotVelocity, targetXInches, targetYInches,
                targetVxInchesPerSecond, targetVyInchesPerSecond,
                config.fixedLaunchAngleDegrees(), Double.NaN, null);
    }

    @Override
    public ShotSolution solveForAngle(Pose robotPose, PoseVelocity robotVelocity,
                                      double targetXInches, double targetYInches,
                                      double exitVelocityInchesPerSecond, Arc arc) {
        requireVelocity(exitVelocityInchesPerSecond);
        Objects.requireNonNull(arc, "arc");
        return solveMoving(robotPose, robotVelocity, targetXInches, targetYInches,
                0.0, 0.0, Double.NaN, exitVelocityInchesPerSecond, arc);
    }

    // ---- moving lead -------------------------------------------------

    private ShotSolution solveMoving(Pose robotPose, PoseVelocity robotVelocity,
                                     double targetX, double targetY,
                                     double targetVx, double targetVy,
                                     double fixedAngleDegrees,
                                     double fixedVelocity, Arc arc) {
        Objects.requireNonNull(robotPose, "robotPose");
        Objects.requireNonNull(robotVelocity, "robotVelocity");
        requireFinite(robotPose.x(), "robotPose.x");
        requireFinite(robotPose.y(), "robotPose.y");
        requireFinite(robotPose.heading(), "robotPose.heading");
        requireFinite(robotVelocity.vxInchesPerSecond(), "robotVelocity.vx");
        requireFinite(robotVelocity.vyInchesPerSecond(), "robotVelocity.vy");
        requireFinite(robotVelocity.omegaRadiansPerSecond(), "robotVelocity.omega");
        requireFinite(targetX, "targetXInches");
        requireFinite(targetY, "targetYInches");
        requireFinite(targetVx, "targetVxInchesPerSecond");
        requireFinite(targetVy, "targetVyInchesPerSecond");

        double offsetRad = Math.toRadians(config.shooterHeadingOffsetDegrees());
        double heading = Math.atan2(targetY - robotPose.y(), targetX - robotPose.x())
                - offsetRad;
        double timeOfFlight = Double.NaN;
        double previousHeading = Double.NaN;
        ShotSolution solution = null;

        for (int i = 0; i < MAX_LEAD_ITERATIONS; i++) {
            // Launch point placed at the heading we are solving for:
            // that is where it sits once the robot has turned to aim.
            double shooterDir = heading + offsetRad;
            double cos = Math.cos(shooterDir);
            double sin = Math.sin(shooterDir);
            double fwd = config.launchOffsetForwardInches();
            double left = config.launchOffsetLeftInches();
            double relX = fwd * cos - left * sin;
            double relY = fwd * sin + left * cos;
            double launchX = robotPose.x() + relX;
            double launchY = robotPose.y() + relY;
            // Launch-point velocity: robot translation plus swing
            // from rotation about the robot center (omega x r).
            double omega = robotVelocity.omegaRadiansPerSecond();
            double launchVx = robotVelocity.vxInchesPerSecond() - omega * relY;
            double launchVy = robotVelocity.vyInchesPerSecond() + omega * relX;

            double aimX = Double.isNaN(timeOfFlight)
                    ? targetX : targetX + (targetVx - launchVx) * timeOfFlight;
            double aimY = Double.isNaN(timeOfFlight)
                    ? targetY : targetY + (targetVy - launchVy) * timeOfFlight;
            double dx = aimX - launchX;
            double dy = aimY - launchY;
            double distance = Math.hypot(dx, dy);
            double lead = Math.hypot(aimX - targetX, aimY - targetY);
            heading = Math.atan2(dy, dx) - offsetRad;

            if (distance < MIN_DISTANCE_INCHES) {
                return new ShotSolution(InfeasibilityReason.TOO_CLOSE, distance,
                        Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                        heading, Double.NaN, Double.NaN, Double.NaN,
                        aimX, aimY, lead);
            }

            solution = stationary(distance, fixedAngleDegrees, fixedVelocity, arc,
                    heading, aimX, aimY, lead);
            if (Double.isNaN(solution.timeOfFlightSeconds())) {
                return solution; // physically impossible at this aim point
            }
            // Both must settle: the launch point is placed at the
            // solved heading, so a still-moving heading means the
            // distance was measured from the wrong point.
            if (!Double.isNaN(timeOfFlight)
                    && Math.abs(solution.timeOfFlightSeconds() - timeOfFlight)
                            <= LEAD_TOLERANCE_SECONDS
                    && Math.abs(heading - previousHeading) <= 1e-12) {
                return solution;
            }
            timeOfFlight = solution.timeOfFlightSeconds();
            previousHeading = heading;
        }

        // Aim point kept running away: report the last numbers, marked.
        return new ShotSolution(InfeasibilityReason.LEAD_DID_NOT_CONVERGE,
                solution.distanceInches(),
                solution.requiredExitVelocityInchesPerSecond(),
                solution.commandedVelocityInchesPerSecond(),
                solution.launchAngleDegrees(), solution.commandedAngleDegrees(),
                solution.headingRadians(), solution.timeOfFlightSeconds(),
                solution.apexHeightInches(), solution.entryAngleDegrees(),
                solution.aimPointXInches(), solution.aimPointYInches(),
                solution.leadOffsetInches());
    }

    // ---- stationary core ----------------------------------------------

    /**
     * One of {@code fixedAngleDegrees} / {@code fixedVelocity} is set,
     * the other NaN. Heading/aim/lead are NaN for distance-only calls.
     */
    private ShotSolution stationary(double distance, double fixedAngleDegrees,
                                    double fixedVelocity, Arc arc,
                                    double heading, double aimX, double aimY,
                                    double lead) {
        if (distance < MIN_DISTANCE_INCHES) {
            return new ShotSolution(InfeasibilityReason.TOO_CLOSE, distance,
                    Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                    heading, Double.NaN, Double.NaN, Double.NaN, aimX, aimY, lead);
        }
        double g = config.gravityInchesPerSecondSquared();
        double h = config.heightDifferenceInches();
        double velocity;
        double angleDegrees;

        if (!Double.isNaN(fixedAngleDegrees)) {
            angleDegrees = fixedAngleDegrees;
            double theta = Math.toRadians(angleDegrees);
            double rise = distance * Math.tan(theta) - h;
            if (rise <= 0.0) {
                return infeasible(InfeasibilityReason.AIM_LINE_BELOW_TARGET,
                        distance, Double.NaN, angleDegrees, heading, aimX, aimY, lead);
            }
            double cos = Math.cos(theta);
            velocity = Math.sqrt(g * distance * distance / (2.0 * cos * cos * rise));
        } else {
            velocity = fixedVelocity;
            double v2 = velocity * velocity;
            double discriminant = v2 * v2 - g * (g * distance * distance + 2.0 * h * v2);
            if (discriminant < 0.0) {
                // Tolerate rounding at exactly-maximum range.
                if (discriminant < -1e-9 * v2 * v2) {
                    return infeasible(InfeasibilityReason.UNREACHABLE_AT_VELOCITY,
                            distance, velocity, Double.NaN, heading, aimX, aimY, lead);
                }
                discriminant = 0.0;
            }
            double root = Math.sqrt(discriminant);
            double tanTheta = (arc == Arc.HIGH ? v2 + root : v2 - root) / (g * distance);
            angleDegrees = Math.toDegrees(Math.atan(tanTheta));
        }

        double theta = Math.toRadians(angleDegrees);
        double horizontal = velocity * Math.cos(theta);
        double vertical = velocity * Math.sin(theta);
        double timeOfFlight = distance / horizontal;
        double apex = config.launchHeightInches() + vertical * vertical / (2.0 * g);
        double entryVertical = vertical - g * timeOfFlight;
        double entryAngle = Math.toDegrees(Math.atan2(-entryVertical, horizontal));

        double commandedVelocity = velocity * config.velocityScale();
        double commandedAngle = angleDegrees + config.angleOffsetDegrees();
        InfeasibilityReason reason = InfeasibilityReason.NONE;
        if (commandedVelocity < config.minCommandedVelocityInchesPerSecond()) {
            reason = InfeasibilityReason.VELOCITY_BELOW_MINIMUM;
        } else if (commandedVelocity > config.maxCommandedVelocityInchesPerSecond()) {
            reason = InfeasibilityReason.VELOCITY_ABOVE_MAXIMUM;
        } else if (commandedAngle < config.minCommandedAngleDegrees()) {
            reason = InfeasibilityReason.ANGLE_BELOW_MINIMUM;
        } else if (commandedAngle > config.maxCommandedAngleDegrees()) {
            reason = InfeasibilityReason.ANGLE_ABOVE_MAXIMUM;
        }

        return new ShotSolution(reason, distance, velocity, commandedVelocity,
                angleDegrees, commandedAngle, heading, timeOfFlight, apex,
                entryAngle, aimX, aimY, lead);
    }

    private ShotSolution infeasible(InfeasibilityReason reason, double distance,
                                    double velocity, double angleDegrees,
                                    double heading, double aimX, double aimY,
                                    double lead) {
        double commandedVelocity = Double.isNaN(velocity)
                ? Double.NaN : velocity * config.velocityScale();
        double commandedAngle = Double.isNaN(angleDegrees)
                ? Double.NaN : angleDegrees + config.angleOffsetDegrees();
        return new ShotSolution(reason, distance, velocity, commandedVelocity,
                angleDegrees, commandedAngle, heading, Double.NaN, Double.NaN,
                Double.NaN, aimX, aimY, lead);
    }

    private static void requireDistance(double distanceInches) {
        if (!Double.isFinite(distanceInches) || distanceInches < 0.0) {
            throw new IllegalArgumentException(
                    "distanceInches must be finite and >= 0, was " + distanceInches);
        }
    }

    private static void requireVelocity(double velocity) {
        if (!Double.isFinite(velocity) || velocity <= 0.0) {
            throw new IllegalArgumentException(
                    "exitVelocityInchesPerSecond must be positive and finite, was "
                            + velocity);
        }
    }

    private static void requireFinite(double value, String what) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(what + " must be finite, was " + value);
        }
    }
}
