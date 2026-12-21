package com.rmsftc.utils.ftc.hardware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.control.PositionController;
import com.rmsftc.utils.control.VelocityController;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;
import com.rmsftc.utils.test.hardware.FakeCRServo;
import com.rmsftc.utils.test.hardware.FakeServo;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class ServoExTest {

    @Test
    void standardPositionDegreesAndCache() {
        FakeServo fake = new FakeServo();
        ServoEx servo = new ServoEx(fake);
        servo.setAngleRange(0, 270);
        servo.setPositionDegrees(135);
        assertEquals("STANDARD", servo.getModeName());
        assertTrue(servo.update(0.02));
        assertEquals(0.5, fake.getPosition(), 1e-9);
        assertEquals(135.0, servo.getPositionDegrees(), 1e-9);
        // Unchanged command is cached.
        assertEquals(1, fake.getPositionWriteCount());
        servo.update(0.02);
        assertEquals(1, fake.getPositionWriteCount());
    }

    @Test
    void standardRangeClampAndPowerThrows() {
        FakeServo fake = new FakeServo();
        ServoEx servo = new ServoEx(fake);
        servo.setRange(0.2, 0.8);
        servo.setPosition(1.0);
        servo.update(0.02);
        assertEquals(0.8, fake.getPosition(), 1e-9);
        assertThrows(UnsupportedOperationException.class, () -> servo.setPower(0.5));
    }

    @Test
    void continuousPowerAndVelocity() {
        FakeCRServo fake = new FakeCRServo();
        ServoEx servo = new ServoEx(fake);
        servo.setPower(0.6);
        assertEquals("CONTINUOUS", servo.getModeName());
        servo.update(0.02);
        assertEquals(0.6, fake.getPower(), 1e-9);
        servo.setVelocity(-0.3);
        servo.update(0.02);
        assertEquals(-0.3, fake.getPower(), 1e-9);
        servo.stopNow();
        assertEquals(0.0, fake.getPower(), 1e-9);
    }

    @Test
    void continuousPositionNeedsSensorThenClosedLoop() {
        FakeCRServo fake = new FakeCRServo();
        ServoEx servo = new ServoEx(fake);
        assertThrows(UnsupportedOperationException.class, () -> servo.setPosition(100));

        AtomicReference<Double> encoder = new AtomicReference<>(0.0);
        servo.setPositionSensor(encoder::get);
        servo.getPositionController().p.set(0.01);
        servo.setPosition(50);
        assertEquals("POSITION", servo.getModeName());
        servo.update(0.02);
        assertEquals(0.5, fake.getPower(), 1e-9);
        encoder.set(50.0);
        assertTrue(servo.atTarget(0.001));
        servo.update(0.02);
        assertEquals(0.0, fake.getPower(), 1e-9);
    }

    @Test
    void customModeRegistryAndPerServo() {
        FakeCRServo fake = new FakeCRServo();
        ServoEx servo = new ServoEx(fake);
        servo.registerMode("HALF", ServoMode.of("HALF", (s, dt) -> 0.5));
        servo.setMode("HALF");
        servo.update(0.02);
        assertEquals(0.5, fake.getPower(), 1e-9);
        assertThrows(IllegalArgumentException.class,
                () -> ServoModes.register("STANDARD", (s, dt) -> 0.0));
        ServoModes.register("TEST_CUSTOM", (s, dt) -> -0.25);
        try {
            servo.setMode("TEST_CUSTOM");
            servo.update(0.02);
            assertEquals(-0.25, fake.getPower(), 1e-9);
        } finally {
            ServoModes.unregister("TEST_CUSTOM");
        }
    }

    @Test
    void limiterSmoothsStandardServo() {
        FakeServo fake = new FakeServo();
        ServoEx servo = new ServoEx(fake, new LimiterConfig(c -> c.maxRate.set(1.0)));
        servo.setPosition(1.0);
        servo.update(0.1);
        assertEquals(0.1, fake.getPosition(), 1e-9);
        servo.update(0.1);
        assertEquals(0.2, fake.getPosition(), 1e-9);
    }

    @Test
    void actuatorInterfacePolymorphism() {
        Actuator servo = new ServoEx(new FakeServo());
        servo.setPosition(0.25);
        servo.update(0.02);
        assertEquals(0.25, servo.getPosition(), 1e-9);
        assertTrue(servo.atTarget(0.001));
    }

    @Test
    void standardPositionClosedLoopUnitsAreFractionCorrection() {
        // Sensor in ticks, hardware in 0..1: controller output is a
        // fraction correction added to the commanded fraction, never
        // sensor ticks + power.
        FakeServo fake = new FakeServo();
        ServoEx servo = new ServoEx(fake);
        servo.setPosition(0.5);
        servo.update(0.02);
        assertEquals(0.5, fake.getPosition(), 1e-9);
        java.util.concurrent.atomic.AtomicReference<Double> encoder =
                new java.util.concurrent.atomic.AtomicReference<>(0.0);
        servo.setPositionSensor(encoder::get, PositionUnit.ticks(560));
        servo.getPositionController().p.set(0.001); // fraction per tick
        servo.setPositionClosedLoop(100);           // ticks
        assertEquals("POSITION", servo.getModeName());
        servo.update(0.02);
        // 0.5 + 0.001*100 = 0.6, not 0 + 0.1 and not clamped sensor units.
        assertEquals(0.6, fake.getPosition(), 1e-9);
        encoder.set(100.0);
        assertTrue(servo.atTarget(0.001));
        servo.update(0.02);
        assertEquals(0.6, fake.getPosition(), 1e-9);
        // Degrees still describe the hardware fraction.
        servo.setAngleRange(0, 180);
        assertEquals(108.0, servo.getPositionDegrees(), 1e-9);
    }

    @Test
    void standardStopAndStopNowHoldLikeMotorEx() {
        FakeServo fake = new FakeServo();
        ServoEx servo = new ServoEx(fake);
        java.util.concurrent.atomic.AtomicReference<Double> encoder =
                new java.util.concurrent.atomic.AtomicReference<>(0.0);
        servo.setPositionSensor(encoder::get, PositionUnit.ticks(560));
        servo.getPositionController().p.set(0.001);
        servo.setPosition(0.5);
        servo.update(0.02);
        servo.setPositionClosedLoop(1000);
        servo.update(0.02);
        // stop(): leaves POSITION, holds current fraction.
        double held = fake.getPosition();
        servo.stop();
        assertEquals("STANDARD", servo.getModeName());
        assertEquals(held, servo.getTargetPosition(), 1e-9);
        assertEquals(0.0, servo.getTargetVelocity(), 0.0);
        servo.update(0.02);
        assertEquals(held, fake.getPosition(), 1e-9);
        // stopNow(): immediate re-write of the hold, not zero.
        servo.setPositionClosedLoop(1000);
        servo.update(0.02);
        held = fake.getPosition();
        int writes = fake.getPositionWriteCount();
        servo.stopNow();
        assertEquals("STANDARD", servo.getModeName());
        assertEquals(held, fake.getPosition(), 1e-9);
        assertTrue(fake.getPositionWriteCount() > writes);
        assertEquals(held, servo.getAppliedPower(), 1e-9);
    }

    @Test
    void standardSetVelocityThrowsAndTypedUnits() {
        FakeServo fake = new FakeServo();
        ServoEx servo = new ServoEx(fake);
        assertThrows(UnsupportedOperationException.class, () -> servo.setVelocity(0.5));
        assertThrows(UnsupportedOperationException.class,
                () -> servo.setVelocity(VelocityUnit.RPM.of(60)));
        assertEquals(0.0, servo.getTargetVelocity(), 0.0);
        // Typed position through degrees, offset included.
        servo.setAngleRange(-90, 90);
        servo.setPosition(PositionUnit.DEGREE.of(0));
        servo.update(0.02);
        assertEquals(0.5, fake.getPosition(), 1e-9);
        assertEquals(0.0, servo.getPositionValue()
                .convertTo(PositionUnit.DEGREE).getValue(), 1e-9);
        servo.setPosition(PositionUnit.REVOLUTION.of(0.25)); // 90 deg = end
        servo.update(0.02);
        assertEquals(1.0, fake.getPosition(), 1e-9);
        assertTrue(servo.atTarget(PositionUnit.DEGREE.of(1)));
    }

    @Test
    void clampedTargetAndAtTarget() {
        FakeServo fake = new FakeServo();
        ServoEx servo = new ServoEx(fake);
        servo.setRange(0.2, 0.8);
        servo.setPosition(1.0);
        assertEquals(0.8, servo.getTargetPosition(), 1e-9);
        servo.update(0.02);
        assertTrue(servo.atTarget(0.001));
        assertEquals(0.0, servo.getPositionError(), 1e-9);
        // Range in degrees/ticks is a unit mix-up: rejected.
        assertThrows(IllegalArgumentException.class, () -> servo.setRange(0, 180));
    }

    @Test
    void continuousTypedVelocityNeedsSensorOrPowerUnit() {
        FakeCRServo fake = new FakeCRServo();
        ServoEx servo = new ServoEx(fake);
        assertThrows(UnsupportedOperationException.class,
                () -> servo.setVelocity(VelocityUnit.RPM.of(60)));
        servo.setVelocity(VelocityUnit.POWER.of(0.4));
        servo.update(0.02);
        assertEquals(0.4, fake.getPower(), 1e-9);
        // With a declared sensor unit, RPM converts to ticks/sec.
        java.util.concurrent.atomic.AtomicReference<Double> encoder =
                new java.util.concurrent.atomic.AtomicReference<>(0.0);
        servo.setPositionSensor(encoder::get, PositionUnit.ticks(560));
        servo.getVelocityController().kV.set(1.0 / 2800.0);
        servo.setVelocity(VelocityUnit.RPM.of(300)); // 2800 ticks/sec
        assertEquals("VELOCITY", servo.getModeName());
        assertEquals(2800.0, servo.getTargetVelocity(), 1e-9);
        servo.update(0.02);
        assertEquals(1.0, fake.getPower(), 1e-9);
    }

    @Test
    void sharedControllerThrowsCopyWorks() {
        PositionController shared = new PositionController();
        new ServoEx(new FakeCRServo(), new LimiterConfig().limiter(),
                new com.rmsftc.utils.control.PowerCache(), shared);
        assertThrows(IllegalStateException.class, () -> new ServoEx(
                new FakeCRServo(), new LimiterConfig().limiter(),
                new com.rmsftc.utils.control.PowerCache(), shared));
        new ServoEx(new FakeCRServo(), new LimiterConfig().limiter(),
                new com.rmsftc.utils.control.PowerCache(), shared.copy());
        VelocityController velocity = new VelocityController();
        new com.rmsftc.utils.ftc.hardware.MotorEx(
                new com.rmsftc.utils.test.hardware.FakeDcMotorEx(), velocity);
        assertThrows(IllegalStateException.class, () -> new ServoEx(
                new FakeCRServo()).getVelocityController().claimOwnership(new Object()));
        assertFalse(new VelocityController().isClaimed());
    }
}
