package com.rmsftc.utils.ftc.hardware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.control.PositionController;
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
        servo.setPositionController(new PositionController(c -> c.p.set(0.01)));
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
}
