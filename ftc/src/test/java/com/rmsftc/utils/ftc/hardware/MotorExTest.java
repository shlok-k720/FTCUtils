package com.rmsftc.utils.ftc.hardware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rmsftc.utils.control.Limiter;
import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.control.PowerCache;
import com.rmsftc.utils.test.hardware.FakeDcMotorEx;

import org.junit.jupiter.api.Test;

class MotorExTest {
    @Test
    void firstUpdateWritesThenUnchangedPowerIsSkipped() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        MotorEx motor = new MotorEx(fake, new LimiterConfig());
        assertTrue(Double.isNaN(motor.getAppliedPower()));
        motor.setPower(0.5);
        // getPower() is what the wrapped motor reports (nothing written
        // yet); getTargetPower() is the stored target.
        assertEquals(0.0, motor.getPower(), 0.0);
        assertEquals(0.5, motor.getTargetPower(), 0.0);
        assertTrue(motor.update(0.02));
        assertEquals(1, fake.getPowerWriteCount());
        assertEquals(0.5, motor.getAppliedPower(), 0.0);
        // Same target again: limiter output unchanged, cache skips the write.
        assertFalse(motor.update(0.02));
        assertFalse(motor.update(0.02));
        assertEquals(1, fake.getPowerWriteCount());
        // Within epsilon: still skipped. Beyond epsilon: written.
        motor.setPower(0.5005);
        assertFalse(motor.update(0.02));
        motor.setPower(0.52); // beyond the 0.01 default epsilon
        assertTrue(motor.update(0.02));
        assertEquals(2, fake.getPowerWriteCount());
        assertEquals(0.52, fake.getPowerHistory().get(1), 1e-12);
    }

    @Test
    void limiterRampsAndCacheSeesLimitedValue() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        LimiterConfig config = new LimiterConfig(c -> c.maxRate.set(1.0));
        MotorEx motor = new MotorEx(fake, config);
        motor.setPower(1.0);
        assertTrue(motor.update(0.1));
        assertEquals(0.1, motor.getAppliedPower(), 1e-12);
        assertTrue(motor.update(0.1));
        assertEquals(0.2, motor.getAppliedPower(), 1e-12);
        assertEquals(2, fake.getPowerWriteCount());
    }

    @Test
    void exactZeroAlwaysWrites() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        MotorEx motor = new MotorEx(fake);
        motor.setPower(0.0005);
        assertTrue(motor.update(0.02));
        motor.setPower(0.0);
        // Within epsilon of 0.0005, but stopping bypasses epsilon.
        assertTrue(motor.update(0.02));
        assertEquals(0.0, motor.getAppliedPower(), 0.0);
        assertFalse(motor.update(0.02));
        assertEquals(2, fake.getPowerWriteCount());
    }

    @Test
    void nonFiniteTargetNeverWritesAndHoldsLastPower() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        MotorEx motor = new MotorEx(fake);
        motor.setPower(0.4);
        assertTrue(motor.update(0.02));
        motor.setPower(Double.NaN);
        assertFalse(motor.update(0.02));
        assertEquals(0.4, motor.getAppliedPower(), 0.0);
        assertEquals(1, fake.getPowerWriteCount());
    }

    @Test
    void stopRampsStopNowWritesImmediately() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        LimiterConfig config = new LimiterConfig(c -> c.maxRate.set(1.0));
        MotorEx motor = new MotorEx(fake, config);
        motor.setPower(1.0);
        motor.update(1.0);
        assertEquals(1.0, motor.getAppliedPower(), 1e-12);
        motor.stop();
        assertEquals(0.0, motor.getTargetPower(), 0.0);
        assertEquals(1.0, motor.getPower(), 0.0); // still applied until update ramps it
        assertTrue(motor.update(0.1));
        assertEquals(0.9, motor.getAppliedPower(), 1e-12);

        int writes = fake.getPowerWriteCount();
        motor.stopNow();
        assertEquals(writes + 1, fake.getPowerWriteCount());
        assertEquals(0.0, motor.getAppliedPower(), 0.0);
        assertEquals(0.0, motor.getLimiter().get(), 0.0);
        // stopNow writes even when already stopped.
        motor.stopNow();
        assertEquals(writes + 2, fake.getPowerWriteCount());
    }

    @Test
    void flushResendsCurrentOutputAndResetForcesNextWrite() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        MotorEx motor = new MotorEx(fake);
        motor.setPower(0.3);
        assertTrue(motor.update(0.02));
        assertFalse(motor.update(0.02));
        assertTrue(motor.flush());
        assertEquals(2, fake.getPowerWriteCount());
        assertEquals(0.3, fake.getPowerHistory().get(1), 1e-12);

        motor.reset();
        assertEquals(0.0, motor.getTargetPower(), 0.0);
        assertTrue(Double.isNaN(motor.getAppliedPower()));
        motor.setPower(0.3);
        assertTrue(motor.update(0.02));
        assertEquals(3, fake.getPowerWriteCount());
    }

    @Test
    void constructorsAndAccessors() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        Limiter limiter = new LimiterConfig().limiter();
        PowerCache cache = new PowerCache(0.01);
        MotorEx motor = new MotorEx(fake, limiter, cache);
        assertSame(fake, motor.getMotor());
        assertSame(limiter, motor.getLimiter());
        assertSame(cache, motor.getCache());

        MotorEx byEpsilon = new MotorEx(new FakeDcMotorEx(), new LimiterConfig().limiter(), 0.05);
        assertEquals(0.05, byEpsilon.getCache().getEpsilon(), 0.0);

        assertThrows(NullPointerException.class, () -> new MotorEx(null, limiter, cache));
        assertThrows(NullPointerException.class, () -> new MotorEx(fake, (Limiter) null, cache));
        assertThrows(NullPointerException.class, () -> new MotorEx(fake, limiter, null));
        assertThrows(NullPointerException.class, () -> new MotorEx(fake, (LimiterConfig) null));
    }

    @Test
    @SuppressWarnings("deprecation")
    void smartMotorStillWorksAsDeprecatedSubclass() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        SmartMotor motor = new SmartMotor(fake, new LimiterConfig());
        motor.setPower(0.25);
        assertTrue(motor.update(0.02));
        assertFalse(motor.update(0.02));
        assertEquals(1, fake.getPowerWriteCount());
        assertTrue(motor instanceof MotorEx);
    }
}
