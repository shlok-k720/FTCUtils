package com.rmsftc.utils.control;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PositionControllerTest {

    @Test
    void gravityOffByDefault() {
        PositionController c = new PositionController(x -> x.kG.set(0.3));
        assertEquals(GravityMode.NONE, c.gravityMode.get());
        assertEquals(0.0, c.evaluate(100, 0, 0.02), 1e-12);
    }

    @Test
    void constantGravityIsElevatorHold() {
        PositionController c = new PositionController(x -> x.setGravityConstant(0.12));
        // Even at target (zero error) the hold power remains.
        assertEquals(0.12, c.evaluate(500, 500, 0.02), 1e-12);
        assertEquals(0.12, c.evaluate(0, 500, 0.02), 1e-12);
    }

    @Test
    void cosineGravityIsArmHold() {
        // Input in ticks, 560 ticks/rev, angle 0 horizontal.
        PositionController c = new PositionController(
                x -> x.setGravityArm(0.25, Math.PI * 2 / 560.0, 0.0));
        assertEquals(0.25, c.evaluate(0, 0, 0.02), 1e-12);          // horizontal
        assertEquals(0.0, c.evaluate(140, 140, 0.02), 1e-12);       // vertical up
        assertEquals(-0.25, c.evaluate(280, 280, 0.02), 1e-12);     // horizontal other side
    }

    @Test
    void cosineGravityAngleSupplierAndOffset() {
        PositionController c = new PositionController(
                x -> x.setGravityArm(0.4, () -> Math.PI / 3));
        assertEquals(0.2, c.evaluate(0, 999, 0.02), 1e-12);
        PositionController offset = new PositionController(
                x -> x.setGravityArm(0.4, 1.0, Math.PI / 2));
        assertEquals(0.0, offset.evaluate(0, 0, 0.02), 1e-12);
    }

    @Test
    void gravityAddsToPidAndKsAndCopies() {
        PositionController c = new PositionController(x -> {
            x.p.set(0.001); x.kS.set(0.05); x.setGravityConstant(0.12);
        });
        assertEquals(0.1 + 0.05 + 0.12, c.evaluate(100, 0, 0.02), 1e-12);
        PositionController copy = c.copy();
        assertEquals(0.27, copy.evaluate(100, 0, 0.02), 1e-12);
        copy.clearGravity();
        assertEquals(0.15, copy.evaluate(100, 0, 0.02), 1e-12);
        assertEquals(0.27, c.evaluate(100, 0, 0.02), 1e-12);
    }

    @Test
    void noDuplicateConstantAndPedroForms() {
        // Constant power is gravity-constant or kS only; at zero error
        // kS vanishes and the elevator hold remains.
        PositionController c = new PositionController(x -> {
            x.p.set(0.001); x.kS.set(0.05); x.setGravityConstant(0.12);
        });
        assertEquals(0.12, c.evaluate(500, 500, 0.02), 1e-12);
        // evaluateWithVelocity(target, error, velocity): P on error,
        // kS on sign(error), gravity constant.
        assertEquals(0.1 + 0.05 + 0.12, c.evaluateWithVelocity(500, 100, 0), 1e-12);
        // Error-only: same, gravity constant exact.
        assertEquals(0.1 + 0.05 + 0.12, c.evaluate(100), 1e-12);
        // Cosine gravity in Pedro form uses measured = target - error.
        PositionController arm = new PositionController(
                x -> x.setGravityArm(0.25, Math.PI * 2 / 560.0, 0.0));
        assertEquals(0.25, arm.evaluateWithVelocity(100, 100, 0), 1e-12);
        assertEquals(0.0, arm.evaluateWithVelocity(240, 100, 0), 1e-12);
    }

    @Test
    void ownershipClaimRejectsSecondOwner() {
        PositionController c = new PositionController();
        Object a = new Object();
        c.claimOwnership(a);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> c.claimOwnership(new Object()));
        org.junit.jupiter.api.Assertions.assertFalse(c.copy().isClaimed());
    }
}
