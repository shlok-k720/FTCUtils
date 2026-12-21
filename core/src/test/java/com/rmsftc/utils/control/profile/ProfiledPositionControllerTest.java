package com.rmsftc.utils.control.profile;

import com.rmsftc.utils.control.sysid.SimulatedMotor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfiledPositionControllerTest {

    @Test
    void noGoalReturnsZeroPower() {
        ProfiledPositionController controller = new ProfiledPositionController(
                ProfileConstraints.of(2000, 8000), ProfileType.TRAPEZOID);
        assertEquals(0.0, controller.calculate(0, 0.02), 0.0);
        assertFalse(controller.hasGoal());
    }

    @Test
    void feedforwardFollowsProfileState() {
        ProfiledPositionController controller = new ProfiledPositionController(
                ProfileConstraints.of(2000, 8000), ProfileType.TRAPEZOID,
                c -> {
                    c.kS.set(0.05);
                    c.kV.set(1.0 / 2800);
                    c.kA.set(0.0002);
                });
        controller.setGoal(3000, 0, 0);
        // First tick: profile accelerating at 8000, velocity ~160 after 0.02 s.
        double power = controller.calculate(0, 0.02);
        ProfileState setpoint = controller.getSetpoint();
        double expected = 0.05 + setpoint.velocity / 2800 + 0.0002 * 8000;
        assertEquals(expected, power, 1e-9);
    }

    @Test
    void simulatedLiftReachesGoalAndSettles() {
        SimulatedMotor plant = new SimulatedMotor(0.05, 1.0 / 2800, 0.0002);
        ProfiledPositionController controller = new ProfiledPositionController(
                ProfileConstraints.of(1500, 6000, 40000), ProfileType.S_CURVE,
                c -> {
                    c.kS.set(0.05);
                    c.kV.set(1.0 / 2800);
                    c.kA.set(0.0002);
                });
        controller.getPositionController().p.set(0.0015);
        controller.setGoal(3000, plant.getPosition(), plant.getVelocity());

        double maxOvershoot = 0;
        for (int i = 0; i < 500; i++) { // 10 s at 50 Hz
            double power = controller.calculate(plant.getPosition(), 0.02);
            plant.setPower(Math.max(-1, Math.min(1, power)));
            plant.update(0.02);
            maxOvershoot = Math.max(maxOvershoot, plant.getPosition() - 3000);
        }
        assertTrue(controller.atGoal(plant.getPosition(), 15),
                "position=" + plant.getPosition());
        assertTrue(maxOvershoot < 150, "overshoot=" + maxOvershoot);
        assertTrue(Math.abs(plant.getTrueVelocity()) < 20,
                "velocity=" + plant.getTrueVelocity());
    }

    @Test
    void retargetMidMoveReplansSmoothly() {
        ProfiledPositionController controller = new ProfiledPositionController(
                ProfileConstraints.of(2000, 8000, 60000), ProfileType.S_CURVE);
        controller.setGoal(3000, 0, 0);
        for (int i = 0; i < 25; i++) controller.calculate(0, 0.02);
        ProfileState before = controller.getSetpoint();
        controller.setGoal(-1000);
        ProfileState after = controller.getSetpoint();
        assertEquals(before.position, after.position, 1e-9);
        assertEquals(before.velocity, after.velocity, 1e-9);
        assertEquals(-1000, controller.getProfile()
                .calculate(controller.getProfile().totalTimeSeconds()).position, 1e-6);
    }

    @Test
    void gravityFromWrappedPositionControllerApplies() {
        ProfiledPositionController controller = new ProfiledPositionController(
                ProfileConstraints.of(2000, 8000), ProfileType.TRAPEZOID);
        controller.getPositionController().setGravityConstant(0.12);
        controller.setGoal(0, 0, 0);
        // At goal, at rest: only gravity hold power.
        assertEquals(0.12, controller.calculate(0, 0.02), 1e-12);
    }

    @Test
    void resetForgetsGoal() {
        ProfiledPositionController controller = new ProfiledPositionController(
                ProfileConstraints.of(2000, 8000), ProfileType.TRAPEZOID);
        controller.setGoal(1000, 0, 0);
        controller.reset();
        assertFalse(controller.hasGoal());
        assertEquals(0.0, controller.calculate(0, 0.02), 0.0);
    }
}
