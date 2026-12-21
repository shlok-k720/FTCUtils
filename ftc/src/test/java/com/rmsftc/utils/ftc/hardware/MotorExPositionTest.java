package com.rmsftc.utils.ftc.hardware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rmsftc.utils.control.MotorConfig;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;
import com.rmsftc.utils.test.hardware.FakeDcMotorEx;

import org.junit.jupiter.api.Test;

class MotorExPositionTest {

    @Test
    void positionModeDrivesToTarget() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        MotorEx motor = new MotorEx(fake);
        motor.getPositionController().p.set(0.002);
        motor.setPosition(1000);
        assertTrue(motor.isPositionMode());
        assertEquals("POSITION", motor.getModeName());
        for (int i = 0; i < 500; i++) {
            motor.update(0.02);
            fake.advance(0.02);
        }
        assertTrue(Math.abs(motor.getPosition() - 1000) < 50,
                "position=" + motor.getPosition());
        assertTrue(motor.atTarget(50));
    }

    @Test
    void positionLimitsClampTarget() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        MotorEx motor = new MotorEx(fake);
        motor.getPositionController().p.set(0.01);
        motor.setPositionLimits(-100, 100);
        motor.setPosition(10000);
        motor.update(0.02);
        // Error seen by controller is 100 ticks, not 10000: power = 1.0 capped by limiter,
        // and with p=0.001 it would be 0.1; verify via a gentler gain instead.
        MotorEx gentle = new MotorEx(new FakeDcMotorEx());
        gentle.getPositionController().p.set(0.001);
        gentle.setPositionLimits(-100, 100);
        gentle.setPosition(10000);
        gentle.update(0.02);
        assertEquals(0.1, gentle.getAppliedPower(), 1e-9);
        assertEquals(100.0, motor.getPositionLimitMax(), 0.0);
    }

    @Test
    void modeSwitchesCleanlyBetweenPowerVelocityPosition() {
        MotorEx motor = new MotorEx(new FakeDcMotorEx());
        motor.setPosition(500);
        assertEquals("POSITION", motor.getModeName());
        motor.setPower(0.3);
        assertEquals("POWER", motor.getModeName());
        motor.setVelocity(100);
        assertEquals("VELOCITY", motor.getModeName());
        motor.setMode("POSITION");
        assertEquals("POSITION", motor.getModeName());
        motor.stop();
        assertEquals("POWER", motor.getModeName());
    }

    @Test
    void actuatorInterfaceAndEncoderReset() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        Actuator motor = new MotorEx(fake);
        motor.setPower(0.5);
        motor.update(0.02);
        fake.advance(0.1);
        assertTrue(motor.getPosition() > 0);
        ((MotorEx) motor).resetEncoder();
        assertEquals(0.0, motor.getPosition(), 1e-9);
    }

    @Test
    void gravityThroughActuator() {
        MotorEx lift = new MotorEx(new FakeDcMotorEx());
        lift.getPositionController().setGravityConstant(0.12);
        lift.setPosition(0);
        lift.update(0.02);
        assertEquals(0.12, lift.getAppliedPower(), 1e-9);

        MotorEx arm = new MotorEx(new FakeDcMotorEx());
        arm.getPositionController().setGravityArm(0.25, Math.PI * 2 / 560.0, 0.0);
        arm.setPosition(0);
        arm.update(0.02);
        assertEquals(0.25, arm.getAppliedPower(), 1e-9);

        // setPower still direct, leaving velocity mode.
        MotorEx vel = new MotorEx(new FakeDcMotorEx());
        vel.setVelocity(0);
        vel.update(0.02);
        vel.setPower(0.3);
        assertEquals("POWER", vel.getModeName());
        vel.update(0.02);
        assertEquals(0.3, vel.getAppliedPower(), 1e-9);
    }

    @Test
    void clampedTargetTypedUnitsAndSharedConfig() {
        MotorConfig config = new MotorConfig(c -> c.ticksPerRev.set(560.0));
        MotorEx a = new MotorEx(new FakeDcMotorEx(), config);
        MotorEx b = new MotorEx(new FakeDcMotorEx(), config); // config shareable
        a.setPositionLimits(-100, 100);
        a.setPosition(10000);
        assertEquals(100.0, a.getTargetPosition(), 0.0);
        assertEquals(100.0, a.getPositionError(), 0.0);
        // Typed: 90 degrees = 140 ticks; 300 RPM = 2800 ticks/sec.
        b.setPosition(PositionUnit.DEGREE.of(90));
        assertEquals(140.0, b.getTargetPosition(), 1e-9);
        assertEquals(90.0, b.getTargetPositionValue()
                .convertTo(PositionUnit.DEGREE).getValue(), 1e-9);
        b.setVelocity(VelocityUnit.RPM.of(300));
        assertEquals(2800.0, b.getTargetVelocity(), 1e-9);
        assertTrue(b.atTarget(PositionUnit.ticks(560).of(10000)));
        // Controllers are not shareable, unlike the config.
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> new MotorEx(new FakeDcMotorEx(), a.getVelocityController()));
        new MotorEx(new FakeDcMotorEx(), a.getVelocityController().copy());
        // stopNow records current position as target, like stop().
        a.stopNow();
        assertEquals(a.getPosition(), a.getTargetPosition(), 0.0);
        assertEquals("POWER", a.getModeName());
    }
}
