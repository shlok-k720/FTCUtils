package com.rmsftc.utils.ftc.hardware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.control.Controller;
import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.control.PowerCache;
import com.rmsftc.utils.control.MotorConfig;
import com.rmsftc.utils.control.VelocityController;
import com.rmsftc.utils.test.FakeClock;
import com.rmsftc.utils.test.hardware.FakeDcMotorEx;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/**
 * Velocity-mode scenarios on a fake motor plant (first-order lag, free
 * speed 2800 ticks/sec by default) stepped with a fake clock: the loop
 * dt comes from the clock, never the wall clock.
 */
class MotorExVelocityTest {

    private static VelocityController shooterController() {
        return new VelocityController(c -> {
            c.p.set(0.001);
            c.kS.set(0.05);
            c.kV.set(1.0 / 2800.0);
        });
    }

    private static MotorConfig shooterMotorConfig() {
        return new MotorConfig(c -> c.ticksPerRev.set(560.0));
    }

    @Test
    void stepResponseReachesTargetVelocity() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        MotorEx motor = new MotorEx(fake, new LimiterConfig(), shooterMotorConfig(), shooterController());
        FakeClock clock = new FakeClock();
        Clock.Helper helper = new Clock.Helper(clock);

        motor.setVelocity(1400.0);
        assertTrue(motor.isVelocityMode());
        assertEquals("VELOCITY", motor.getModeName());
        assertEquals(1400.0, motor.getTargetVelocity(), 0.0);

        int writes = 0;
        for (int i = 0; i < 250; i++) {
            clock.add(20_000_000L); // 20 ms loop
            helper.update();
            double dt = i == 0 ? 0.02 : helper.dtSeconds();
            if (motor.update(dt)) writes++;
            fake.advance(dt);
        }
        // Settled near the target (P + feedforward, small steady-state
        // error from the kS term is corrected by P).
        assertEquals(1400.0, motor.getVelocity(), 60.0);
        assertEquals(150.0, motor.getVelocityRpm(), 7.0); // 1400 tps / 560 tpr * 60
        assertTrue(motor.getPosition() > 1000, "encoder must have advanced");
        assertEquals(motor.getPosition(), motor.getCurrentPosition());
        // The cache suppressed most writes once the power settled.
        assertTrue(writes < 250, "cache should skip settled writes, wrote " + writes);
        assertTrue(motor.getAppliedPower() > 0.4 && motor.getAppliedPower() < 0.7);
    }

    @Test
    void feedforwardOnlyIgnoresMeasurement() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        VelocityController config = new VelocityController(c -> {
            c.kS.set(0.05);
            c.kV.set(1.0 / 2800.0);
        });
        MotorEx motor = new MotorEx(fake, config);
        motor.setVelocity(1400.0);
        assertTrue(motor.update(0.02));
        assertEquals(0.55, motor.getAppliedPower(), 1e-12);
        // Measurement moves, feedforward does not: cache skips the rewrite.
        fake.setMeasuredVelocity(1400.0);
        assertFalse(motor.update(0.02));
        assertEquals(1, fake.getPowerWriteCount());
        // Zero target: no kS push, exact zero always writes.
        motor.setVelocity(0.0);
        assertTrue(motor.update(0.02));
        assertEquals(0.0, motor.getAppliedPower(), 0.0);
    }

    @Test
    void accelerationFeedforwardOnTargetRamp() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        VelocityController config = new VelocityController(c -> c.kA.set(0.00001));
        MotorEx motor = new MotorEx(fake, config);
        motor.setVelocity(1000.0);
        assertTrue(motor.update(0.02));
        assertEquals(0.0, motor.getAppliedPower(), 0.0); // first call: no kick
        motor.setVelocity(2000.0);
        assertTrue(motor.update(0.02));
        // a = 1000 / 0.02 = 50000 ticks/sec^2, kA * a = 0.5.
        assertEquals(0.5, motor.getAppliedPower(), 1e-9);
        assertTrue(motor.update(0.02));
        assertEquals(0.0, motor.getAppliedPower(), 0.0); // target steady again
    }

    @Test
    void saturationThroughLimiterOutputRange() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        LimiterConfig limiter = new LimiterConfig(c -> c.maxOutput.set(0.5));
        MotorEx motor = new MotorEx(fake, limiter, shooterController());
        motor.setVelocity(100000.0); // unreachable: controller asks for >> 1
        assertTrue(motor.update(0.02));
        assertEquals(0.5, motor.getAppliedPower(), 0.0);

        // Default limiter saturates at 1.
        MotorEx plain = new MotorEx(new FakeDcMotorEx(), shooterController());
        plain.setVelocity(100000.0);
        assertTrue(plain.update(0.02));
        assertEquals(1.0, plain.getAppliedPower(), 0.0);
    }

    @Test
    void maxVelocityClampsTarget() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        VelocityController config = new VelocityController(c -> c.kV.set(1.0 / 2800.0));
        MotorEx motor = new MotorEx(fake,
                new MotorConfig(c -> c.maxVelocity.set(1400.0)), config);
        motor.setVelocity(2800.0);
        assertTrue(motor.update(0.02));
        assertEquals(0.5, motor.getAppliedPower(), 1e-12); // clamped to 1400
        assertEquals(2800.0, motor.getTargetVelocity(), 0.0); // target kept as set
    }

    @Test
    void limiterRateAndCacheApplyToVelocityOutput() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        LimiterConfig limiter = new LimiterConfig(c -> c.maxRate.set(1.0));
        VelocityController config = new VelocityController(c -> c.kV.set(1.0 / 2800.0));
        // Small cache epsilon so the ramp steps are not swallowed.
        MotorEx motor = new MotorEx(fake, limiter.limiter(), new PowerCache(0.001), config);
        motor.setVelocity(2800.0); // feedforward asks for 1.0 immediately
        assertTrue(motor.update(0.1));
        assertEquals(0.1, motor.getAppliedPower(), 1e-12); // rate-limited
        assertTrue(motor.update(0.1));
        assertEquals(0.2, motor.getAppliedPower(), 1e-12);

        // Cache: a velocity change too small to move power past epsilon
        // does not write.
        MotorEx cached = new MotorEx(new FakeDcMotorEx(),
                new VelocityController(c -> c.kV.set(1.0 / 2800.0)));
        cached.setVelocity(1400.0);
        assertTrue(cached.update(0.02));
        cached.setVelocity(1410.0); // power 0.5 -> ~0.5036, within 0.01 epsilon
        assertFalse(cached.update(0.02));
        cached.setVelocity(1500.0); // power ~0.5357, beyond epsilon
        assertTrue(cached.update(0.02));
    }

    @Test
    void rpmConversionUsesConfigThenMotorType() {
        FakeDcMotorEx fake = new FakeDcMotorEx(); // motor type: 560 ticks/rev
        MotorEx motor = new MotorEx(fake, new MotorConfig());
        motor.setVelocityRpm(150.0);
        assertEquals(1400.0, motor.getTargetVelocity(), 1e-9);
        assertEquals(150.0, motor.getTargetVelocityRpm(), 1e-9);
        fake.setMeasuredVelocity(2800.0);
        assertEquals(300.0, motor.getVelocityRpm(), 1e-9);

        // Config ticksPerRev wins over the motor type.
        MotorEx configured = new MotorEx(new FakeDcMotorEx(),
                new MotorConfig(c -> c.ticksPerRev.set(280.0)));
        configured.setVelocityRpm(150.0);
        assertEquals(700.0, configured.getTargetVelocity(), 1e-9);
    }

    @Test
    void modeSwitchIsCleanAndResetsController() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        VelocityController config = new VelocityController(c -> {
            c.i.set(0.001);
            c.kV.set(1.0 / 2800.0);
        });
        MotorEx motor = new MotorEx(fake, config);
        assertTrue(motor.isPowerMode());

        motor.setVelocity(1400.0);
        motor.update(0.02); // integral: 0.001 * 1400 * 0.02 = 0.028, FF 0.5
        assertEquals(0.528, motor.getAppliedPower(), 1e-9);
        motor.update(0.02); // integral grows again
        assertEquals(0.556, motor.getAppliedPower(), 1e-9);

        // setPower exits velocity mode.
        motor.setPower(0.25);
        assertTrue(motor.isPowerMode());
        assertEquals("POWER", motor.getModeName());
        assertTrue(motor.update(0.02));
        assertEquals(0.25, motor.getAppliedPower(), 0.0);

        // Re-entering velocity resets the integral: back to 0.528, not 0.584.
        motor.setVelocity(1400.0);
        assertTrue(motor.isVelocityMode());
        motor.update(0.02);
        assertEquals(0.528, motor.getAppliedPower(), 1e-9);

        // Re-selecting velocity every loop does not reset it.
        motor.setVelocity(1400.0);
        motor.update(0.02);
        assertEquals(0.556, motor.getAppliedPower(), 1e-9);

        // stop() / stopNow() / reset() all land in POWER.
        motor.stop();
        assertTrue(motor.isPowerMode());
        assertEquals(0.0, motor.getTargetVelocity(), 0.0);
        motor.setVelocity(1400.0);
        motor.stopNow();
        assertTrue(motor.isPowerMode());
        assertEquals(0.0, motor.getAppliedPower(), 0.0);
        motor.setVelocity(1400.0);
        motor.reset();
        assertTrue(motor.isPowerMode());
        assertTrue(Double.isNaN(motor.getAppliedPower()));
    }

    @Test
    void customControllerReplacesBuiltInLoop() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        MotorEx motor = new MotorEx(fake, shooterController());
        // Any Controller works: here, proportional only, via the abstraction.
        motor.setVelocityController(Controller.proportional(0.001));
        motor.setVelocity(500.0);
        assertTrue(motor.update(0.02));
        assertEquals(0.5, motor.getAppliedPower(), 1e-12);
        // Replacing the controller restores the built-in loop.
        motor.setVelocityController(shooterController());
        motor.setVelocity(1400.0);
        assertTrue(motor.update(0.02));
        assertEquals(1.0, motor.getAppliedPower(), 0.0); // P+FF asks > 1, limiter saturates
    }

    @Test
    void customModesRegisterGloballyAndPerMotor() {
        AtomicInteger enters = new AtomicInteger();
        AtomicInteger exits = new AtomicInteger();
        MotorMode hold = new MotorMode() {
            @Override public double computePower(MotorEx motor, double dtSeconds) {
                return Math.max(-0.5, Math.min(0.5, 0.01 * (100 - motor.getPosition())));
            }
            @Override public String name() { return "HOLD_TEST"; }
            @Override public void onEnter(MotorEx motor) { enters.incrementAndGet(); }
            @Override public void onExit(MotorEx motor) { exits.incrementAndGet(); }
        };
        MotorModes.register("HOLD_TEST", hold);
        try {
            assertTrue(MotorModes.isRegistered("HOLD_TEST"));
            assertTrue(MotorModes.names().contains("HOLD_TEST"));
            assertSame(hold, MotorModes.get("HOLD_TEST"));

            FakeDcMotorEx fake = new FakeDcMotorEx();
            MotorEx motor = new MotorEx(fake, shooterController());
            motor.setMode("HOLD_TEST");
            assertEquals("HOLD_TEST", motor.getModeName());
            assertEquals(1, enters.get());
            // Custom output still goes through limiter + cache.
            assertTrue(motor.update(0.02));
            assertEquals(0.5, motor.getAppliedPower(), 0.0); // clamped by the mode
            assertFalse(motor.update(0.02)); // unchanged: cache skips

            // setVelocity leaves the custom mode cleanly.
            motor.setVelocity(1400.0);
            assertTrue(motor.isVelocityMode());
            assertEquals(1, exits.get());
            // setPower too.
            motor.setMode("HOLD_TEST");
            motor.setPower(0.0);
            assertTrue(motor.isPowerMode());
            assertEquals(2, exits.get());
            assertEquals(2, enters.get());
        } finally {
            assertTrue(MotorModes.unregister("HOLD_TEST"));
        }
        assertFalse(MotorModes.isRegistered("HOLD_TEST"));
        assertThrows(IllegalArgumentException.class, () -> MotorModes.get("HOLD_TEST"));
    }

    @Test
    void perMotorModeShadowsGlobalAndBuiltInsAreReserved() {
        MotorModes.register("SHADOW_TEST", MotorModes.of("SHADOW_TEST", (m, dt) -> 0.1));
        try {
            MotorEx motor = new MotorEx(new FakeDcMotorEx());
            motor.registerMode("SHADOW_TEST", MotorModes.of("SHADOW_TEST", (m, dt) -> 0.2));
            motor.setMode("SHADOW_TEST");
            assertTrue(motor.update(0.02));
            assertEquals(0.2, motor.getAppliedPower(), 0.0); // per-motor wins

            MotorEx other = new MotorEx(new FakeDcMotorEx());
            other.setMode("SHADOW_TEST");
            assertTrue(other.update(0.02));
            assertEquals(0.1, other.getAppliedPower(), 0.0); // global for others
        } finally {
            MotorModes.unregister("SHADOW_TEST");
        }

        MotorEx motor = new MotorEx(new FakeDcMotorEx());
        assertThrows(IllegalArgumentException.class,
                () -> MotorModes.register("POWER", (m, dt) -> 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> MotorModes.register("VELOCITY", (m, dt) -> 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> motor.registerMode("POWER", (m, dt) -> 0.0));
        assertThrows(IllegalArgumentException.class, () -> motor.setMode("NOPE_TEST"));
        assertFalse(MotorModes.unregister("POWER"));
        // Built-ins resolve by name.
        motor.setMode("VELOCITY");
        assertTrue(motor.isVelocityMode());
        motor.setMode("POWER");
        assertTrue(motor.isPowerMode());
        assertSame(MotorModes.POWER, motor.getMode());
    }

    @Test
    void constructorsAndNullChecks() {
        FakeDcMotorEx fake = new FakeDcMotorEx();
        MotorConfig config = shooterMotorConfig();
        VelocityController controller = shooterController();
        MotorEx motor = new MotorEx(fake, config, controller);
        assertSame(config, motor.getMotorConfig());
        assertSame(controller, motor.getVelocityController());
        // setMotorConfig does not touch the controller.
        motor.setMotorConfig(new MotorConfig());
        assertSame(controller, motor.getVelocityController());
        assertThrows(NullPointerException.class,
                () -> new MotorEx(fake, (MotorConfig) null));
        assertThrows(NullPointerException.class,
                () -> new MotorEx(fake, (VelocityController) null));
        assertThrows(NullPointerException.class,
                () -> new MotorEx(fake, new LimiterConfig(), null, null));
        assertThrows(NullPointerException.class, () -> motor.setMode((MotorMode) null));
        assertThrows(NullPointerException.class, () -> motor.setVelocityController(null));
        assertThrows(NullPointerException.class, () -> motor.setMotorConfig(null));
    }
}
