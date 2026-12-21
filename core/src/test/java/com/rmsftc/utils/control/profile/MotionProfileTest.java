package com.rmsftc.utils.control.profile;

import com.rmsftc.utils.math.units.basic.AccelerationUnit;
import com.rmsftc.utils.math.units.basic.JerkUnit;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MotionProfileTest {

    private static final ProfileConstraints TRAP = ProfileConstraints.of(2000, 8000);
    private static final ProfileConstraints SCURVE =
            ProfileConstraints.of(2000, 8000, 60000);

    @Test
    void trapezoidCruiseMoveExactStates() {
        MotionProfile profile = new TrapezoidProfile(TRAP, ProfileState.atRest(0), 3000);
        // Accel 0.25 s (250 ticks), cruise 2500 ticks at 2000/s = 1.25 s, decel 0.25 s.
        assertEquals(1.75, profile.totalTimeSeconds(), 1e-9);
        ProfileState mid = profile.calculate(0.125);
        assertEquals(62.5, mid.position, 1e-9);
        assertEquals(1000, mid.velocity, 1e-9);
        assertEquals(8000, mid.acceleration, 1e-9);
        ProfileState cruise = profile.calculate(1.0);
        assertEquals(1750, cruise.position, 1e-9);
        assertEquals(2000, cruise.velocity, 1e-9);
        assertEquals(0, cruise.acceleration, 1e-9);
        assertEquals(3000, profile.calculate(1.75).position, 1e-9);
        assertEquals(0, profile.calculate(99).velocity, 1e-9);
        assertEquals(0, profile.calculate(-5).position, 1e-9);
        assertTrue(profile.isFinished(1.75));
    }

    @Test
    void trapezoidTriangularShortMove() {
        MotionProfile profile = TrapezoidProfile.fromRest(TRAP, 0, 100);
        double peak = Math.sqrt(8000.0 * 100);
        assertEquals(2 * peak / 8000, profile.totalTimeSeconds(), 1e-9);
        assertEquals(peak, profile.calculate(profile.totalTimeSeconds() / 2).velocity, 1e-6);
        assertEquals(100, profile.calculate(profile.totalTimeSeconds()).position, 1e-9);
    }

    @Test
    void trapezoidReverseAndNegativeGoal() {
        MotionProfile profile = TrapezoidProfile.fromRest(TRAP, 3000, 0);
        assertEquals(1.75, profile.totalTimeSeconds(), 1e-9);
        assertEquals(-2000, profile.calculate(1.0).velocity, 1e-9);
        assertEquals(0, profile.calculate(1.75).position, 1e-9);
    }

    @Test
    void trapezoidMovingStartTowardGoal() {
        MotionProfile profile = new TrapezoidProfile(TRAP,
                new ProfileState(0, 1000, 0), 3000);
        assertEquals(3000, profile.calculate(profile.totalTimeSeconds()).position, 1e-6);
        assertEquals(0, profile.calculate(profile.totalTimeSeconds()).velocity, 1e-9);
        assertTrue(profile.totalTimeSeconds() < 1.75);
        assertLimitsRespected(profile, TRAP);
    }

    @Test
    void trapezoidMovingAwayBrakesThenReturns() {
        MotionProfile profile = new TrapezoidProfile(TRAP,
                new ProfileState(1000, -1000, 0), 2000);
        // Braking distance 1000^2/(2*8000) = 62.5 ticks backward first.
        double minPosition = Double.MAX_VALUE;
        for (ProfileState state : profile.sample(0.005)) {
            minPosition = Math.min(minPosition, state.position);
        }
        assertEquals(937.5, minPosition, 1.0);
        assertEquals(2000, profile.calculate(profile.totalTimeSeconds()).position, 1e-6);
    }

    @Test
    void trapezoidTooFastToStopOvershootsAndReturns() {
        // Stopping distance from 2000/s is 250 ticks; goal is 100 away.
        MotionProfile profile = new TrapezoidProfile(TRAP,
                new ProfileState(0, 2000, 0), 100);
        double maxPosition = Double.MIN_VALUE;
        for (ProfileState state : profile.sample(0.005)) {
            maxPosition = Math.max(maxPosition, state.position);
        }
        assertEquals(250, maxPosition, 1.0);
        assertEquals(100, profile.calculate(profile.totalTimeSeconds()).position, 1e-6);
        assertEquals(0, profile.calculate(profile.totalTimeSeconds()).velocity, 1e-9);
    }

    @Test
    void trapezoidGoalVelocityHandoff() {
        MotionProfile profile = new TrapezoidProfile(TRAP, ProfileState.atRest(0),
                3000, 1000);
        ProfileState end = profile.calculate(profile.totalTimeSeconds());
        assertEquals(3000, end.position, 1e-6);
        assertEquals(1000, end.velocity, 1e-9);
    }

    @Test
    void unreachableGoalVelocityThrows() {
        assertThrows(IllegalArgumentException.class, () ->
                new TrapezoidProfile(TRAP, ProfileState.atRest(0), 10, 2000));
        assertThrows(IllegalArgumentException.class, () ->
                new TrapezoidProfile(TRAP, ProfileState.atRest(0), 3000, -500));
        assertThrows(IllegalArgumentException.class, () ->
                new TrapezoidProfile(TRAP, ProfileState.atRest(0), 3000, 3000));
    }

    @Test
    void zeroDistanceMoveIsEmpty() {
        MotionProfile profile = TrapezoidProfile.fromRest(TRAP, 500, 500);
        assertEquals(0, profile.totalTimeSeconds(), 1e-12);
        assertEquals(500, profile.calculate(0).position, 1e-12);
        assertTrue(profile.isFinished(0));
    }

    @Test
    void sCurveRespectsAllLimitsAndEndsAtGoal() {
        MotionProfile profile = new SCurveProfile(SCURVE, ProfileState.atRest(0), 3000);
        assertLimitsRespected(profile, SCURVE);
        ProfileState end = profile.calculate(profile.totalTimeSeconds());
        assertEquals(3000, end.position, 1e-6);
        assertEquals(0, end.velocity, 1e-9);
        assertEquals(0, end.acceleration, 1e-9);
        // Smooth start: acceleration begins at zero, unlike trapezoid.
        assertEquals(0, profile.calculate(0).acceleration, 1e-12);
        // Jerk limiting makes it slower than the trapezoid.
        assertTrue(profile.totalTimeSeconds()
                > new TrapezoidProfile(TRAP, ProfileState.atRest(0), 3000)
                        .totalTimeSeconds());
    }

    @Test
    void sCurveShortMoveNeverReachesLimits() {
        MotionProfile profile = SCurveProfile.fromRest(SCURVE, 0, 50);
        assertLimitsRespected(profile, SCURVE);
        assertEquals(50, profile.calculate(profile.totalTimeSeconds()).position, 1e-6);
        double peakVelocity = 0;
        double peakAcceleration = 0;
        for (ProfileState state : profile.sample(0.002)) {
            peakVelocity = Math.max(peakVelocity, Math.abs(state.velocity));
            peakAcceleration = Math.max(peakAcceleration, Math.abs(state.acceleration));
        }
        assertTrue(peakVelocity < 2000);
        assertTrue(peakAcceleration < 8000);
    }

    @Test
    void sCurveMovingAndOvershootStarts() {
        MotionProfile moving = new SCurveProfile(SCURVE,
                new ProfileState(0, 1500, 0), 3000);
        assertEquals(3000, moving.calculate(moving.totalTimeSeconds()).position, 1e-6);
        assertLimitsRespected(moving, SCURVE);

        MotionProfile overshoot = new SCurveProfile(SCURVE,
                new ProfileState(0, 2000, 0), 100);
        assertEquals(100, overshoot.calculate(overshoot.totalTimeSeconds()).position, 1e-6);
        assertEquals(0, overshoot.calculate(overshoot.totalTimeSeconds()).velocity, 1e-9);

        MotionProfile away = new SCurveProfile(SCURVE,
                new ProfileState(1000, -800, 0), 2000);
        assertEquals(2000, away.calculate(away.totalTimeSeconds()).position, 1e-6);
    }

    @Test
    void sCurveRequiresFiniteJerk() {
        assertThrows(IllegalArgumentException.class, () ->
                new SCurveProfile(TRAP, ProfileState.atRest(0), 100));
    }

    @Test
    void typedConstraintsConvertIntoPositionUnitFamily() {
        ProfileConstraints typed = new ProfileConstraints(
                PositionUnit.ticks(560),
                VelocityUnit.RPM.of(200),
                AccelerationUnit.RPM_PER_SECOND.of(800),
                JerkUnit.ticksPerSecondCubed(560).of(60000));
        // 200 RPM on a 560-tick motor = 200/60*560 ticks/s.
        assertEquals(200.0 / 60 * 560, typed.getMaxVelocity(), 1e-9);
        assertEquals(800.0 / 60 * 560, typed.getMaxAcceleration(), 1e-9);
        assertEquals(60000, typed.getMaxJerk(), 1e-9);
        assertEquals(200, typed.maxVelocityValue()
                .convertTo(VelocityUnit.RPM).getValue(), 1e-9);
    }

    @Test
    void constraintValidationAndBuilder() {
        assertThrows(IllegalArgumentException.class,
                () -> ProfileConstraints.of(0, 8000));
        assertThrows(IllegalArgumentException.class,
                () -> ProfileConstraints.of(2000, -1));
        assertThrows(IllegalArgumentException.class,
                () -> ProfileConstraints.of(2000, 8000, Double.NaN));
        ProfileConstraints built = ProfileConstraints.builder(PositionUnit.ticks(560))
                .maxVelocity(VelocityUnit.RPM.of(200))
                .maxAcceleration(8000)
                .maxJerk(60000)
                .build();
        assertEquals(60000, built.getMaxJerk(), 1e-9);
        assertEquals(90000, built.withMaxJerk(90000).getMaxJerk(), 1e-9);
    }

    @Test
    void profileTypeFactoryAndSampling() {
        MotionProfile profile = ProfileType.S_CURVE.create(SCURVE,
                ProfileState.atRest(0), 1000);
        assertEquals(ProfileType.S_CURVE, profile.getType());
        List<ProfileState> states = profile.sample(0.1);
        assertEquals(0, states.get(0).position, 1e-12);
        assertEquals(1000, states.get(states.size() - 1).position, 1e-6);
        // Positions monotonic for a rest-to-rest forward move.
        for (int i = 1; i < states.size(); i++) {
            assertTrue(states.get(i).position >= states.get(i - 1).position - 1e-9);
        }
        assertThrows(IllegalArgumentException.class, () -> profile.sample(0));
    }

    @Test
    void profileStateTypedValues() {
        ProfileState state = new ProfileState(560, 1120, 5600);
        assertEquals(1.0, state.positionValue(PositionUnit.ticks(560))
                .convertTo(PositionUnit.REVOLUTION).getValue(), 1e-12);
        assertEquals(120, state.velocityValue(VelocityUnit.ticksPerSecond(560))
                .convertTo(VelocityUnit.RPM).getValue(), 1e-9);
        assertThrows(IllegalArgumentException.class,
                () -> new ProfileState(Double.NaN, 0, 0));
    }

    private static void assertLimitsRespected(MotionProfile profile,
                                              ProfileConstraints constraints) {
        double dt = 0.002;
        ProfileState previous = null;
        for (double t = 0; t <= profile.totalTimeSeconds(); t += dt) {
            ProfileState state = profile.calculate(t);
            assertTrue(Math.abs(state.velocity)
                            <= constraints.getMaxVelocity() + 1e-6,
                    "velocity " + state.velocity + " at t=" + t);
            assertTrue(Math.abs(state.acceleration)
                            <= constraints.getMaxAcceleration() + 1e-6,
                    "acceleration " + state.acceleration + " at t=" + t);
            if (previous != null && Double.isFinite(constraints.getMaxJerk())) {
                double jerk = (state.acceleration - previous.acceleration) / dt;
                assertTrue(Math.abs(jerk) <= constraints.getMaxJerk() * 1.001 + 1e-6,
                        "jerk " + jerk + " at t=" + t);
            }
            previous = state;
        }
    }
}
