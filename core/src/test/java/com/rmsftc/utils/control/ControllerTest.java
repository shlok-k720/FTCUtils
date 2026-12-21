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
    void evaluateWithVelocityUsesMinusKdVelocity() {
        Controller pid = Controller.pid(1.0, 0.0, 0.5);
        // P: 1*(10-4)=6, D: -0.5*velocity(2) = -1.
        assertEquals(5.0, pid.evaluateWithVelocity(10.0, 4.0, 2.0), 1e-12);
        // Compositions forward velocity.
        Controller sum = Controller.sum(Controller.derivative(0.5), Controller.constant(1.0));
        assertEquals(0.0, sum.evaluateWithVelocity(0.0, 0.0, 2.0), 1e-12);
        assertEquals(-2.0, Controller.derivative(0.5).negate()
                .evaluateWithVelocity(0.0, 0.0, -4.0), 1e-12);
    }

    @Test
    void pvsFactory() {
        VelocityController v = Controller.pvs(0.001, 1.0 / 2800.0, 0.05);
        // P 0 + kV*1400=0.5 + kS 0.05.
        assertEquals(0.55, v.evaluate(1400.0, 1400.0, 0.02), 1e-12);
        assertEquals(0.001, v.p.get(), 0.0);
    }
}
