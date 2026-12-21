package com.rmsftc.utils.ballistics.examples;

import com.rmsftc.utils.ballistics.CurrentShot;
import com.rmsftc.utils.ballistics.ProjectileShooterSolver;
import com.rmsftc.utils.ballistics.ShadowShooter;
import com.rmsftc.utils.ballistics.ShotComparison;
import com.rmsftc.utils.ballistics.ShooterConfig;
import com.rmsftc.utils.estimation.PoseVelocity;
import com.rmsftc.utils.math.Pose;

/**
 * Shadow-mode wiring, in Java. Compile-checked by the test build;
 * not run as a test. The numbers (heights, 64-degree fixed angle,
 * wheel size) are placeholders — measure yours.
 *
 * <p>The pattern: your existing shot code keeps computing and
 * driving its command exactly as before. Each loop you also hand
 * that command to {@link ShadowShooter#observe}, which solves the
 * same shot from physics (with moving-robot lead), logs the delta,
 * and drives nothing. After a practice session, read
 * {@code shadow.stats()}: if the solver matches your scoring shots
 * within tolerance, it has earned a try at driving; if the velocity
 * delta is a consistent percentage, fold it into
 * {@code velocityScale} and shadow again.
 */
public final class ShooterShadowExample {

    // Goal center, field inches (Pedro frame).
    private static final double GOAL_X = 132;
    private static final double GOAL_Y = 132;

    // Flywheel conversion for the current command: ticks/sec to
    // commanded inches/sec at the wheel surface. The solver's
    // velocity scale must be calibrated against this same
    // conversion, or the shadow delta measures units, not physics.
    private static final double WHEEL_CIRCUMFERENCE_INCHES = Math.PI * 3.0;
    private static final double TICKS_PER_REV = 28.0;

    private final ShadowShooter shadow = ShadowShooter.builder(
            new ProjectileShooterSolver(ShooterConfig.builder()
                    .heightsInches(12, 38)          // exit point, goal center
                    .fixedLaunchAngleDegrees(64)    // measured ball angle
                    .launchOffsetInches(6, 0)       // exit 6 in ahead of center
                    .velocityScale(1.0)             // calibrate from shadow logs
                    .commandedVelocityBoundsInchesPerSecond(0, 420)
                    .build()))
            .velocityToleranceInchesPerSecond(5)
            .headingToleranceDegrees(1)
            .logIntervalMillis(250)
            .build();

    /**
     * Call every loop. {@code currentFlywheelTicksPerSecond} and the
     * robot heading are what your existing code is commanding/aiming
     * right now; they are observed, never changed.
     *
     * @return one telemetry line summarizing solver vs current
     */
    public String loop(Pose robotPose, PoseVelocity robotVelocity,
                       double currentFlywheelTicksPerSecond) {
        double currentInchesPerSecond = currentFlywheelTicksPerSecond
                / TICKS_PER_REV * WHEEL_CIRCUMFERENCE_INCHES;
        CurrentShot current = CurrentShot.velocityAndHeading(
                currentInchesPerSecond, robotPose.heading());

        ShotComparison comparison = shadow.observe(
                robotPose, robotVelocity, GOAL_X, GOAL_Y, current);

        // Existing aim/spin code goes here, untouched. Shadow mode
        // has driven nothing; `current` is still exactly your command.
        return comparison.summary();
    }

    /** End-of-session evidence: did the solver agree with trusted shots? */
    public String sessionSummary() {
        return shadow.stats().toString();
    }

    public static void main(String[] args) {
        ShooterShadowExample example = new ShooterShadowExample();
        // Stationary, then strafing sideways (lead should appear).
        System.out.println(example.loop(
                new Pose(60, 60, Math.PI / 4), PoseVelocity.zero(), 900));
        System.out.println(example.loop(
                new Pose(60, 60, Math.PI / 4), new PoseVelocity(0, 30, 0), 900));
        System.out.println(example.sessionSummary());
    }
}
