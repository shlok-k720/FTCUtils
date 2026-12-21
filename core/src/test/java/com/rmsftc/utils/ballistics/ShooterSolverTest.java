package com.rmsftc.utils.ballistics;

import com.rmsftc.utils.estimation.PoseVelocity;
import com.rmsftc.utils.math.Pose;
import com.rmsftc.utils.math.units.basic.AngleUnit;
import com.rmsftc.utils.math.units.basic.DistanceUnit;
import com.rmsftc.utils.math.units.basic.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShooterSolverTest {

    private static final double G =
            ShooterConfig.STANDARD_GRAVITY_INCHES_PER_SECOND_SQUARED;

    private static ShooterSolver solver(double launchH, double targetH, double angleDeg) {
        return new ProjectileShooterSolver(ShooterConfig.builder()
                .heightsInches(launchH, targetH)
                .fixedLaunchAngleDegrees(angleDeg)
                .build());
    }

    /** Independent check: fly the solved shot and see where it is at the target. */
    private static void assertTrajectoryHits(ShooterConfig config, ShotSolution s) {
        double theta = Math.toRadians(s.launchAngleDegrees());
        double v = s.requiredExitVelocityInchesPerSecond();
        double t = s.timeOfFlightSeconds();
        double horizontal = v * Math.cos(theta) * t;
        double height = config.launchHeightInches()
                + v * Math.sin(theta) * t - 0.5 * G * t * t;
        assertEquals(s.distanceInches(), horizontal, 1e-6, "horizontal travel");
        assertEquals(config.targetHeightInches(), height, 1e-6, "height at target");
    }

    @Test
    void fixedAngleFlatGroundMatchesRangeFormula() {
        // 45 degrees, same height: range = v^2/g, apex = range/4, entry = 45.
        ShotSolution s = solver(0, 0, 45).solveForVelocity(100);
        assertTrue(s.feasible(), s.toString());
        assertEquals(Math.sqrt(G * 100), s.requiredExitVelocityInchesPerSecond(), 1e-9);
        assertEquals(25.0, s.apexHeightInches(), 1e-9);
        assertEquals(45.0, s.entryAngleDegrees(), 1e-9);
        assertTrue(Double.isNaN(s.headingRadians()), "distance-only has no heading");
        assertTrajectoryHits(solver(0, 0, 45).config(), s);
    }

    @Test
    void fixedAngleHitsAcrossDistancesAndHeights() {
        double[][] cases = {
                {12, 38, 64, 40}, {12, 38, 64, 96}, {12, 38, 64, 140},
                {6, 24, 50, 72}, {18, 10, 35, 60}, {0, 0, 30, 120},
        };
        for (double[] c : cases) {
            ShooterSolver solver = solver(c[0], c[1], c[2]);
            ShotSolution s = solver.solveForVelocity(c[3]);
            assertTrue(s.feasible(), s.toString());
            assertEquals(c[2], s.launchAngleDegrees(), 1e-12);
            assertTrajectoryHits(solver.config(), s);
        }
    }

    @Test
    void aimLineBelowTargetIsInfeasibleNotHugeVelocity() {
        // 20-degree shooter, target 38 in up, 50 in away: aim line at
        // 50*tan(20) = 18 in < 38 in, so no velocity reaches.
        ShotSolution s = solver(0, 38, 20).solveForVelocity(50);
        assertFalse(s.feasible());
        assertEquals(InfeasibilityReason.AIM_LINE_BELOW_TARGET, s.reason());
        assertTrue(Double.isNaN(s.commandedVelocityInchesPerSecond()));
    }

    @Test
    void fixedVelocityLowAndHighArcsBothHit() {
        ShooterSolver solver = solver(12, 38, 64);
        ShotSolution low = solver.solveForAngle(96, 320, Arc.LOW);
        ShotSolution high = solver.solveForAngle(96, 320, Arc.HIGH);
        assertTrue(low.feasible(), low.toString());
        assertTrue(high.feasible(), high.toString());
        assertTrue(low.launchAngleDegrees() < high.launchAngleDegrees());
        assertTrue(low.timeOfFlightSeconds() < high.timeOfFlightSeconds());
        assertTrajectoryHits(solver.config(), low);
        assertTrajectoryHits(solver.config(), high);
        // Default arc is LOW.
        assertEquals(low.launchAngleDegrees(),
                solver.solveForAngle(96, 320).launchAngleDegrees(), 1e-12);
    }

    @Test
    void fixedVelocityArcsMeetAtMaxRangeAndFailBeyond() {
        ShooterSolver solver = solver(0, 0, 45);
        double v = Math.sqrt(G * 100); // max range exactly 100 at 45 degrees
        assertEquals(45.0, solver.solveForAngle(100, v, Arc.LOW)
                .launchAngleDegrees(), 1e-6);
        assertEquals(45.0, solver.solveForAngle(100, v, Arc.HIGH)
                .launchAngleDegrees(), 1e-6);
        ShotSolution beyond = solver.solveForAngle(101, v, Arc.LOW);
        assertFalse(beyond.feasible());
        assertEquals(InfeasibilityReason.UNREACHABLE_AT_VELOCITY, beyond.reason());
        assertTrue(Double.isNaN(beyond.launchAngleDegrees()));
    }

    @Test
    void boundsAndCalibrationAreAppliedToCommandedValues() {
        ShooterSolver solver = new ProjectileShooterSolver(ShooterConfig.builder()
                .heightsInches(12, 38)
                .fixedLaunchAngleDegrees(64)
                .velocityScale(1.1)
                .angleOffsetDegrees(-2.0)
                .commandedVelocityBoundsInchesPerSecond(100, 300)
                .build());
        ShotSolution s = solver.solveForVelocity(96);
        assertEquals(s.requiredExitVelocityInchesPerSecond() * 1.1,
                s.commandedVelocityInchesPerSecond(), 1e-9);
        assertEquals(62.0, s.commandedAngleDegrees(), 1e-12);
        assertTrajectoryHits(solver.config(), s); // physics fields unchanged

        ShotSolution tooFast = solver.solveForVelocity(200);
        assertFalse(tooFast.feasible());
        assertEquals(InfeasibilityReason.VELOCITY_ABOVE_MAXIMUM, tooFast.reason());
        assertTrue(tooFast.commandedVelocityInchesPerSecond() > 300,
                "numbers kept, not clamped: " + tooFast);

        ShooterSolver angleBounded = new ProjectileShooterSolver(
                ShooterConfig.builder()
                        .fixedLaunchAngleDegrees(64)
                        .commandedAngleBoundsDegrees(0, 60)
                        .build());
        assertEquals(InfeasibilityReason.ANGLE_ABOVE_MAXIMUM,
                angleBounded.solveForVelocity(96).reason());
    }

    @Test
    void typedUnitsFitDistanceAngleTime() {
        ShooterSolver solver = new ProjectileShooterSolver(ShooterConfig.builder()
                .launchHeight(DistanceUnit.FOOT.of(1))       // ~12 in
                .targetHeight(DistanceUnit.INCH.of(38))
                .fixedLaunchAngle(AngleUnit.DEGREE.of(64))
                .build());
        assertEquals(12.0, solver.config().launchHeightInches(), 0.01);
        ShotSolution s = solver.solveForVelocity(DistanceUnit.FOOT.of(8)); // 96 in
        assertTrue(s.feasible(), s.toString());
        assertEquals(96.0, s.distance().convertTo(DistanceUnit.INCH).getValue(), 0.01);
        assertEquals(64.0, s.launchAngle().convertTo(AngleUnit.DEGREE).getValue(), 1e-12);
        assertEquals(s.timeOfFlightSeconds(),
                s.timeOfFlight().convertTo(TimeUnit.SECOND).getValue(), 1e-12);
    }

    @Test
    void poseSolveStationaryHeadingDistanceAndOffsets() {
        ShooterSolver solver = solver(12, 38, 64);
        ShotSolution s = solver.solve(new Pose(24, 72, 0), PoseVelocity.zero(), 120, 72);
        assertTrue(s.feasible(), s.toString());
        assertEquals(96.0, s.distanceInches(), 1e-9);
        assertEquals(0.0, s.headingRadians(), 1e-9);
        assertEquals(0.0, s.leadOffsetInches(), 1e-9);
        assertEquals(120.0, s.aimPointXInches(), 1e-9);

        // Target straight "north": heading +90 degrees.
        ShotSolution north = solver.solve(
                new Pose(72, 24, 0), PoseVelocity.zero(), 72, 120);
        assertEquals(Math.PI / 2, north.headingRadians(), 1e-9);

        // Launch point 6 in forward of center: distance shrinks by 6.
        ShooterSolver offset = new ProjectileShooterSolver(ShooterConfig.builder()
                .heightsInches(12, 38)
                .fixedLaunchAngleDegrees(64)
                .launchOffsetInches(6, 0)
                .build());
        assertEquals(90.0, offset.solve(new Pose(24, 72, 0), PoseVelocity.zero(),
                120, 72).distanceInches(), 1e-9);

        // Rear shooter: robot must point away from the target.
        ShooterSolver rear = new ProjectileShooterSolver(ShooterConfig.builder()
                .heightsInches(12, 38)
                .fixedLaunchAngleDegrees(64)
                .shooterHeadingOffsetDegrees(180)
                .build());
        double heading = rear.solve(new Pose(24, 72, 0), PoseVelocity.zero(),
                120, 72).headingRadians();
        assertEquals(Math.PI, Math.abs(heading), 1e-9);
    }

    /** Fly a moving shot: ball inherits robot velocity; check it lands on target. */
    private static void assertMovingShotHits(ShooterSolver solver, Pose robotPose,
                                             PoseVelocity robotVelocity,
                                             double targetX, double targetY,
                                             double targetVx, double targetVy) {
        ShotSolution s = solver.solve(robotPose, robotVelocity, targetX, targetY,
                targetVx, targetVy);
        assertTrue(s.feasible(), s.toString());
        ShooterConfig config = solver.config();
        double shooterDir = s.headingRadians()
                + Math.toRadians(config.shooterHeadingOffsetDegrees());
        double relX = config.launchOffsetForwardInches() * Math.cos(shooterDir)
                - config.launchOffsetLeftInches() * Math.sin(shooterDir);
        double relY = config.launchOffsetForwardInches() * Math.sin(shooterDir)
                + config.launchOffsetLeftInches() * Math.cos(shooterDir);
        double launchX = robotPose.x() + relX;
        double launchY = robotPose.y() + relY;
        double omega = robotVelocity.omegaRadiansPerSecond();
        double launchVx = robotVelocity.vxInchesPerSecond() - omega * relY;
        double launchVy = robotVelocity.vyInchesPerSecond() + omega * relX;

        double theta = Math.toRadians(s.launchAngleDegrees());
        double horizontalSpeed = s.requiredExitVelocityInchesPerSecond()
                * Math.cos(theta);
        double t = s.timeOfFlightSeconds();
        double ballX = launchX + (horizontalSpeed * Math.cos(shooterDir) + launchVx) * t;
        double ballY = launchY + (horizontalSpeed * Math.sin(shooterDir) + launchVy) * t;
        double ballZ = config.launchHeightInches()
                + s.requiredExitVelocityInchesPerSecond() * Math.sin(theta) * t
                - 0.5 * G * t * t;
        assertEquals(targetX + targetVx * t, ballX, 1e-6, "ball x at tof");
        assertEquals(targetY + targetVy * t, ballY, 1e-6, "ball y at tof");
        assertEquals(config.targetHeightInches(), ballZ, 1e-6, "ball z at tof");
    }

    @Test
    void movingLeadSidewaysAimsAgainstMotionAndHits() {
        ShooterSolver solver = solver(12, 38, 64);
        Pose pose = new Pose(24, 72, 0);
        PoseVelocity sideways = new PoseVelocity(0, 30, 0); // strafing +y
        ShotSolution s = solver.solve(pose, sideways, 120, 72);
        assertTrue(s.feasible(), s.toString());
        assertTrue(s.aimPointYInches() < 72, "aim against drift: " + s);
        assertTrue(s.headingRadians() < 0, "heading leads against drift: " + s);
        assertEquals(30 * s.timeOfFlightSeconds(), s.leadOffsetInches(), 1e-6);
        assertMovingShotHits(solver, pose, sideways, 120, 72, 0, 0);
    }

    @Test
    void movingTowardTargetNeedsLessVelocityAwayNeedsMore() {
        ShooterSolver solver = solver(12, 38, 64);
        Pose pose = new Pose(24, 72, 0);
        double still = solver.solve(pose, PoseVelocity.zero(), 120, 72)
                .requiredExitVelocityInchesPerSecond();
        double toward = solver.solve(pose, new PoseVelocity(40, 0, 0), 120, 72)
                .requiredExitVelocityInchesPerSecond();
        double away = solver.solve(pose, new PoseVelocity(-40, 0, 0), 120, 72)
                .requiredExitVelocityInchesPerSecond();
        assertTrue(toward < still && still < away,
                toward + " < " + still + " < " + away);
        assertMovingShotHits(solver, pose, new PoseVelocity(40, 0, 0), 120, 72, 0, 0);
        assertMovingShotHits(solver, pose, new PoseVelocity(-40, 25, 0), 120, 72, 0, 0);
    }

    @Test
    void movingTargetAndRotationSwingAreLed() {
        ShooterSolver solver = new ProjectileShooterSolver(ShooterConfig.builder()
                .heightsInches(12, 38)
                .fixedLaunchAngleDegrees(64)
                .launchOffsetInches(6, 0)
                .build());
        // Target sliding +y: aim ahead of it.
        ShotSolution s = solver.solve(new Pose(24, 72, 0), PoseVelocity.zero(),
                120, 72, 0, 20);
        assertTrue(s.aimPointYInches() > 72, "aim ahead of target: " + s);
        assertMovingShotHits(solver, new Pose(24, 72, 0), PoseVelocity.zero(),
                120, 72, 0, 20);
        // Rotating robot: launch point 6 in forward swings sideways.
        assertMovingShotHits(solver, new Pose(24, 72, 0),
                new PoseVelocity(0, 0, 1.5), 120, 72, 0, 0);
        // Fixed-velocity angle solve with lead also lands.
        ShotSolution angled = solver.solveForAngle(new Pose(24, 72, 0),
                new PoseVelocity(0, 30, 0), 120, 72, 340, Arc.LOW);
        assertTrue(angled.feasible(), angled.toString());
        assertTrue(angled.headingRadians() < 0);
    }

    @Test
    void tooCloseAndInvalidInputs() {
        ShooterSolver solver = solver(12, 38, 64);
        ShotSolution s = solver.solve(new Pose(120, 72, 0), PoseVelocity.zero(), 120, 72);
        assertFalse(s.feasible());
        assertEquals(InfeasibilityReason.TOO_CLOSE, s.reason());

        assertThrows(IllegalArgumentException.class, () -> solver.solveForVelocity(-1));
        assertThrows(IllegalArgumentException.class,
                () -> solver.solveForVelocity(Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> solver.solveForVelocity(96, 90));
        assertThrows(IllegalArgumentException.class,
                () -> solver.solveForAngle(96, 0, Arc.LOW));
        assertThrows(IllegalArgumentException.class, () -> ShooterConfig.builder()
                .fixedLaunchAngleDegrees(95).build());
        assertThrows(IllegalArgumentException.class, () -> ShooterConfig.builder()
                .velocityScale(0).build());
    }
}
