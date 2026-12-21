package com.rmsftc.utils.power;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PowerSystemTest {

    @AfterEach
    void tearDown() {
        PowerSystem.resetShared();
    }

    private static PowerSystem system(FakeClock clock) {
        BrownoutConfig config = BrownoutConfig.builder()
                .confirmSamples(1)
                .recoverySamples(1)
                .smoothingAlpha(1.0)
                .build();
        return new PowerSystem(clock, config, 20.0);
    }

    @Test
    void brownoutDeratesBudgetAutomatically() {
        PowerSystem power = system(new FakeClock());
        power.budget().register(
                CurrentConsumer.of("drive", CurrentPriority.CRITICAL));
        power.updateVoltage(13.0);
        assertEquals(1.0, power.budget().getDerateFactor(), 1e-9);
        power.updateVoltage(11.0); // WARNING
        assertEquals(0.75, power.budget().getDerateFactor(), 1e-9);
        Allocation a = power.budget().request("drive", 20).allocate();
        assertEquals(15, a.grantedFor("drive"), 1e-9);
        power.updateVoltage(10.0); // CRITICAL
        assertEquals(0.45, power.budget().getDerateFactor(), 1e-9);
        power.updateVoltage(13.0); // stepwise: WARNING first
        assertEquals(BrownoutState.WARNING, power.brownout().getState());
        power.updateVoltage(13.0);
        assertEquals(BrownoutState.NORMAL, power.brownout().getState());
        assertEquals(1.0, power.budget().getDerateFactor(), 1e-9);
    }

    @Test
    void autoDerateCanBeTurnedOff() {
        PowerSystem power = system(new FakeClock());
        power.setAutoDerate(false);
        power.updateVoltage(10.0);
        assertEquals(BrownoutState.CRITICAL, power.brownout().getState());
        assertEquals(1.0, power.budget().getDerateFactor(), 1e-9);
    }

    @Test
    void loopSamplesVoltageRunsTasksAndTimesLoop() {
        FakeClock clock = new FakeClock();
        PowerSystem power = system(clock);
        AtomicReference<Double> voltage = new AtomicReference<>(13.0);
        power.setVoltageSupplier(voltage::get);
        AtomicInteger reads = new AtomicInteger();
        power.scheduler().read("bulk", 1, reads::incrementAndGet);
        power.profiler().setLoopBudgetMillis(20);

        power.loop();
        clock.advanceMillis(14);
        ScheduleResult result = power.loop();
        assertEquals(2, reads.get());
        assertEquals(1, power.profiler().getLoopCount());
        assertEquals(14.0,
                power.profiler().getLoopStats().getMeanMillis(), 1e-9);
        assertEquals(1, result.getRan().size());
        assertTrue(power.summary().contains("Brownout NORMAL"));
        assertTrue(power.summary().contains("Scheduler"));
    }

    @Test
    void loopWithoutSupplierSkipsVoltage() {
        PowerSystem power = system(new FakeClock());
        power.loop();
        assertEquals(0, power.brownout().getSampleCount());
    }

    @Test
    void sharedInstanceAndReset() {
        PowerSystem a = PowerSystem.shared();
        assertSame(a, PowerSystem.shared());
        PowerSystem custom = system(new FakeClock());
        PowerSystem.setShared(custom);
        assertSame(custom, PowerSystem.shared());

        custom.budget().register(
                CurrentConsumer.of("drive", CurrentPriority.NORMAL));
        custom.updateVoltage(10.0);
        custom.reset();
        assertEquals(BrownoutState.NORMAL, custom.brownout().getState());
        assertEquals(1.0, custom.budget().getDerateFactor(), 1e-9);
        assertTrue(custom.budget().isRegistered("drive"));
    }
}
