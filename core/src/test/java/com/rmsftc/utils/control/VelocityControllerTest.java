package com.rmsftc.utils.control;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VelocityControllerTest {

    @Test
    void defaultsAreZeroGains() {
        VelocityController config = new VelocityController();
        assertEquals(0.0, config.p.get());
        assertEquals(0.0, config.kS.get());
        assertEquals(0.0, config.kV.get());
        assertEquals(0.0, config.kA.get());
        assertEquals(0.0, config.evaluate(1400.0, 0.0, 0.02), 0.0);
    }

    @Test
    void feedforwardOnlyIsSva() {
        Controller ff = Controller.feedforward(0.05, 1.0 / 2800.0, 0.0);
        // kS + kV * target, independent of the measurement.
        assertEquals(0.05 + 0.5, ff.evaluate(1400.0, 0.0, 0.02), 1e-12);
        assertEquals(0.05 + 0.5, ff.evaluate(1400.0, 9999.0, 0.02), 1e-12);
        // Sign flips with the target; zero target has no static-friction push.
        assertEquals(-0.05 - 0.5, ff.evaluate(-1400.0, 0.0, 0.02), 1e-12);
        assertEquals(0.0, ff.evaluate(0.0, 0.0, 0.02), 0.0);
    }

    @Test
    void feedforwardAccelerationUsesExplicitDt() {
        Controller ff = Controller.feedforward(0.0, 0.0, 0.001);
        // First call: no previous setpoint, no acceleration kick.
        assertEquals(0.0, ff.evaluate(1000.0, 0.0, 0.02), 0.0);
        // Target ramps 1000 -> 1100 in 0.02 s: a = 5000, kA * a = 5.
        assertEquals(5.0, ff.evaluate(1100.0, 0.0, 0.02), 1e-9);
        // Steady target: no acceleration term.
        assertEquals(0.0, ff.evaluate(1100.0, 0.0, 0.02), 0.0);
        // dt = 0: no kick, and the change is not lost — it is seen over
        // the next real dt (1100 -> 1200 over 0.02 s).
        assertEquals(0.0, ff.evaluate(1200.0, 0.0, 0.0), 0.0);
        assertEquals(5.0, ff.evaluate(1200.0, 0.0, 0.02), 1e-9);
        // Reset forgets the previous setpoint.
        ff.reset();
        assertEquals(0.0, ff.evaluate(5000.0, 0.0, 0.02), 0.0);
    }

    @Test
    void integralAndDerivativeUseExplicitDt() {
        Controller integral = Controller.integral(1.0);
        // Error 100 for 0.02 s, twice: integral = 2, then 4.
        assertEquals(2.0, integral.evaluate(100.0, 0.0, 0.02), 1e-12);
        assertEquals(4.0, integral.evaluate(100.0, 0.0, 0.02), 1e-12);
        // dt = 0 / NaN: no growth.
        assertEquals(4.0, integral.evaluate(100.0, 0.0, 0.0), 1e-12);
        assertEquals(4.0, integral.evaluate(100.0, 0.0, Double.NaN), 1e-12);
        integral.reset();
        assertEquals(0.0, integral.evaluate(0.0, 0.0, 0.02), 0.0);

        Controller derivative = Controller.derivative(0.001);
        assertEquals(0.0, derivative.evaluate(100.0, 0.0, 0.02), 0.0); // first call
        // Error 100 -> 50 in 0.02 s: d(error)/dt = -2500, * 0.001 = -2.5.
        assertEquals(-2.5, derivative.evaluate(100.0, 50.0, 0.02), 1e-9);
        assertEquals(0.0, derivative.evaluate(100.0, 50.0, 0.02), 0.0);
    }

    @Test
    void composedControllerForwardsDtAndReset() {
        Controller controller = new VelocityController(c -> {
            c.p.set(0.001);
            c.i.set(0.001);
            c.kV.set(1.0 / 2800.0);
        });
        // P: 0.001 * 1400 = 1.4; I: 0.001 * (1400 * 0.02) = 0.028; FF: 0.5.
        assertEquals(1.4 + 0.028 + 0.5, controller.evaluate(1400.0, 0.0, 0.02), 1e-9);
        // Second call at target: P = 0, I holds 0.028, FF = 0.5.
        assertEquals(0.028 + 0.5, controller.evaluate(1400.0, 1400.0, 0.02), 1e-9);
        // Reset reaches the integral inside the sum.
        controller.reset();
        assertEquals(0.5, controller.evaluate(1400.0, 1400.0, 0.02), 1e-9);
    }

    @Test
    void gainsReadLiveAndCopyIsIndependent() {
        VelocityController a = new VelocityController(c -> c.kV.set(1.0 / 2800.0));
        VelocityController b = a.copy();
        assertEquals(0.5, a.evaluate(1400.0, 0.0, 0.02), 1e-12);
        assertEquals(0.5, b.evaluate(1400.0, 0.0, 0.02), 1e-12);
        // Gains read live on the controller they belong to...
        a.kV.set(2.0 / 2800.0);
        assertEquals(1.0, a.evaluate(1400.0, 0.0, 0.02), 1e-12);
        // ...but a copy has its own gain Vars.
        assertEquals(0.5, b.evaluate(1400.0, 0.0, 0.02), 1e-12);
        assertTrue(a != b);
    }

    @Test
    void pidfPlusFeedforwardParts() {
        VelocityController config = new VelocityController(c -> {
            c.f.set(0.1);
            c.kS.set(0.05);
        });
        assertEquals(0.1, config.pidf().evaluate(1400.0, 0.0, 0.02), 1e-12);
        assertEquals(0.05, config.feedforward().evaluate(1400.0, 0.0, 0.02), 1e-12);
    }

    @Test
    void gravityUtilityParityWithPositionController() {
        VelocityController elevator = new VelocityController(c -> c.setGravityConstant(0.12));
        assertEquals(0.12, elevator.evaluate(0.0, 0.0, 0.02), 1e-12);
        VelocityController arm = new VelocityController(
                c -> c.setGravityArm(0.25, () -> 140.0, Math.PI * 2 / 560.0, 0.0));
        assertEquals(0.25 * Math.cos(Math.PI / 2), arm.gravityFeedforward(), 1e-12);
        assertEquals(0.25, arm.gravityFeedforward(0.0), 1e-12);
        VelocityController copy = arm.copy();
        assertEquals(arm.gravityFeedforward(), copy.gravityFeedforward(), 1e-12);
        copy.clearGravity();
        assertEquals(0.0, copy.gravityFeedforward(), 1e-12);
    }
}
