package com.rmsftc.utils.control;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ControllerTest {

    @Test
    void evaluateFromErrorAlone() {
        // Pedro calculate(error): error is setpoint - input.
        assertEquals(6.0, Controller.proportional(2.0).evaluate(3.0), 1e-12);
        assertEquals(Controller.pidf(2.0, 0.0, 0.0, 0.5).evaluate(3.0, 0.0),
                Controller.pidf(2.0, 0.0, 0.0, 0.5).evaluate(3.0), 1e-12);
    }

    @Test
    void evaluateWithVelocityIsTargetErrorVelocity() {
        // Pedro calculate(target, error, velocity): second arg is the
        // ERROR, not the measured input.
        Controller pid = Controller.pid(1.0, 0.0, 0.5);
        // P: 1*error(6)=6, D: -0.5*velocity(2) = -1.
        assertEquals(5.0, pid.evaluateWithVelocity(10.0, 6.0, 2.0), 1e-12);
        // Same numbers as (setpoint, input) would give P=1*(10-6)=4;
        // error semantics must not do that.
        assertEquals(6.0, Controller.proportional(1.0)
                .evaluateWithVelocity(10.0, 6.0, 0.0), 1e-12);
        // Compositions forward target/error/velocity.
        Controller sum = Controller.sum(Controller.derivative(0.5), Controller.constant(1.0));
        assertEquals(0.0, sum.evaluateWithVelocity(0.0, 0.0, 2.0), 1e-12);
        assertEquals(-2.0, Controller.derivative(0.5).negate()
                .evaluateWithVelocity(0.0, 0.0, -4.0), 1e-12);
        // Piecewise selects on |error| directly.
        Controller piecewise = Controller.proportional(1.0)
                .with(Controller.proportional(10.0), 5.0);
        assertEquals(60.0, piecewise.evaluateWithVelocity(100.0, 6.0, 0.0), 1e-12);
        assertEquals(4.0, piecewise.evaluateWithVelocity(100.0, 4.0, 0.0), 1e-12);
        assertEquals(60.0, piecewise.evaluate(6.0), 1e-12);
    }

    @Test
    void evaluateErrorFeedforwardIsStaticFrictionOnly() {
        // No target: kS*sign(error), no kV*error term.
        Controller ff = Controller.feedforward(0.05, 1.0 / 2800.0, 0.0);
        assertEquals(0.05, ff.evaluate(1400.0), 1e-12);
        assertEquals(-0.05, ff.evaluate(-1400.0), 1e-12);
        assertEquals(0.0, ff.evaluate(0.0), 1e-12);
        // With a target, feedforward scales the target (sign included),
        // whatever the error is.
        assertEquals(0.55, ff.evaluateWithVelocity(1400.0, 0.0, 0.0), 1e-12);
        assertEquals(-0.55, ff.evaluateWithVelocity(-1400.0, 500.0, 0.0), 1e-12);
    }

    @Test
    void pvsFactory() {
        VelocityController v = Controller.pvs(0.001, 1.0 / 2800.0, 0.05);
        // P 0 + kV*1400=0.5 + kS 0.05.
        assertEquals(0.55, v.evaluate(1400.0, 1400.0, 0.02), 1e-12);
        assertEquals(0.001, v.p.get(), 0.0);
        // Pedro form: kP*error + kV*target + kS*sign(target).
        assertEquals(0.1 + 0.5 + 0.05, v.evaluateWithVelocity(1400.0, 100.0, 0.0), 1e-12);
        // Error-only: kP*error + kS*sign(error), no kV term.
        assertEquals(0.1 + 0.05, v.evaluate(100.0), 1e-12);
        assertEquals(-0.1 - 0.05, v.evaluate(-100.0), 1e-12);
    }
}
