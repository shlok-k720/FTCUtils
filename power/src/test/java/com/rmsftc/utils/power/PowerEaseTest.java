package com.rmsftc.utils.power;

import com.rmsftc.utils.power.caching.BulkReadCache;
import com.rmsftc.utils.power.caching.WriteChannel;
import com.rmsftc.utils.power.caching.WriteCoalescer;
import com.rmsftc.utils.power.caching.WriteKind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The ease layer: builder, facade, loop template, shortcuts. */
class PowerEaseTest {

    @AfterEach
    void tearDown() {
        PowerSystem.resetShared();
    }

    private static BrownoutConfig fastBrownout() {
        return BrownoutConfig.builder()
                .thresholds(11.5, 10.5)
                .confirmSamples(1)
                .recoverySamples(1)
                .smoothingAlpha(1.0)
                .build();
    }

    @Test
    void builderWiresEverythingInOneChain() {
        AtomicReference<Double> voltage = new AtomicReference<>(13.0);
        AtomicInteger reads = new AtomicInteger();
        AtomicInteger writes = new AtomicInteger();
        List<Double> motorValues = new ArrayList<>();
        List<BrownoutEvent> events = new ArrayList<>();
        PowerSystem power = PowerSystem.builder()
                .clock(new FakeClock())
                .voltageSupplier(voltage::get)
                .brownoutConfig(fastBrownout())
                .budgetAmps(20.0)
                .reserveAmps(2.0)
                .consumer("drive", CurrentPriority.CRITICAL, 12.0)
                .consumerWithFloor("shooter", CurrentPriority.HIGH, 1.5)
                .consumer("intake", CurrentPriority.NORMAL)
                .read("encoders", reads::incrementAndGet)
                .write("servos", 2, writes::incrementAndGet)
                .maxTasksPerLoop(4)
                .loopBudgetMillis(20)
                .onBrownout(events::add)
                .motor("drive", "control", motorValues::add)
                .servo("claw", "expansion", 0.002, 50, v -> { })
                .parallelize(true, false)
                .bulkHub("control", () -> { })
                .bulkRead("control", "ticks", () -> 42)
                .build();

        assertEquals(20.0, power.budget().getBudgetAmps(), 1e-9);
        assertEquals(18.0, power.budget().effectiveBudgetAmps(), 1e-9);
        assertEquals(4, power.scheduler().getMaxTasksPerLoop());
        assertEquals(20.0, power.profiler().getLoopBudgetMillis(), 1e-9);
        assertTrue(power.writes().isParallelizeMotors());
        assertFalse(power.writes().isParallelizeServos());
        assertEquals(1.5, power.budget().getConsumers().get(1)
                .getMinAmps(), 1e-9);

        power.refreshAndLoop();
        power.refreshAndLoop();
        assertEquals(2, reads.get());
        assertEquals(1, writes.get());
        assertEquals(42, power.bulkReads().<Integer>get("ticks").get());

        voltage.set(11.0); // WARNING
        power.loop();
        assertEquals(BrownoutState.WARNING, power.brownoutState());
        assertTrue(power.isBrownout());
        assertEquals(11.0, power.batteryVoltage(), 1e-9);
        assertEquals(0.75, power.derateFactor(), 1e-9);
        assertEquals(1, events.size());
    }

    @Test
    void builderBrownoutThresholdsShortcut() {
        PowerSystem power = PowerSystem.builder()
                .brownout(11.8, 10.8)
                .build();
        assertEquals(11.8, power.brownout().getConfig()
                .getWarnVoltage(), 1e-9);
        assertEquals(10.8, power.brownout().getConfig()
                .getCriticalVoltage(), 1e-9);
        assertEquals(CurrentBudget.DEFAULT_BUDGET_AMPS,
                power.budget().getBudgetAmps(), 1e-9);
    }

    @Test
    void facadeChainsAndLoopShortcuts() {
        List<Double> motorValues = new ArrayList<>();
        PowerSystem power = PowerSystem.create(() -> 13.0);
        assertSame(power, power
                .withReserveAmps(0)
                .withLoopBudgetMillis(20)
                .withMaxTasksPerLoop(4)
                .consumer("drive", CurrentPriority.CRITICAL)
                .motor("drive", motorValues::add));

        Allocation allocation = power
                .requestPower("drive", 1.0, 36.0) // wants 36A of 18A
                .allocate();
        assertEquals(18.0, allocation.grantedFor("drive"), 1e-9);
        assertEquals(18.0, power.grantedFor("drive"), 1e-9);
        assertEquals(0.5, power.scaleFor("drive"), 1e-9);
        assertEquals(0.5, power.applyToPower("drive", 1.0), 1e-9);

        power.queueScaled("drive", 1.0);
        assertTrue(motorValues.isEmpty()); // not flushed yet
        power.endLoop();
        assertEquals(1, motorValues.size());
        assertEquals(0.5, motorValues.get(0), 1e-9);
    }

    @Test
    void runLoopOrderAndFlushOnThrow() {
        List<String> order = new ArrayList<>();
        PowerSystem power = PowerSystem.builder()
                .bulkRead("ticks", () -> {
                    order.add("bulk");
                    return 1;
                })
                .read("task", () -> order.add("task"))
                .motor("drive", v -> order.add("flush"))
                .build();

        power.runLoop(() -> {
            order.add("body");
            power.queue("drive", 0.5);
        });
        assertEquals(
                java.util.Arrays.asList("bulk", "task", "body", "flush"),
                order);

        order.clear();
        assertThrows(IllegalStateException.class, () ->
                power.runLoop(() -> {
                    power.queue("drive", 0.25);
                    throw new IllegalStateException("boom");
                }));
        assertTrue(order.contains("flush")); // flushed despite throw
    }

    @Test
    void loopAloneSkipsBulkAndFlush() {
        AtomicInteger bulkReads = new AtomicInteger();
        List<Double> motorValues = new ArrayList<>();
        PowerSystem power = PowerSystem.builder()
                .bulkRead("ticks", bulkReads::incrementAndGet)
                .motor("drive", motorValues::add)
                .build();
        power.queue("drive", 0.5);
        power.loop(); // unchanged semantics: no bulk, no flush
        assertEquals(0, bulkReads.get());
        assertTrue(motorValues.isEmpty());
        power.refreshAndLoop();
        assertEquals(1, bulkReads.get());
        power.flushWrites();
        assertEquals(1, motorValues.size());
    }

    @Test
    void sharedWithVoltageSupplier() {
        PowerSystem power = PowerSystem.shared(() -> 12.5);
        assertSame(power, PowerSystem.shared());
        power.loop();
        assertEquals(12.5, power.batteryVoltage(), 1e-9);
    }

    @Test
    void componentShortcuts() {
        // Consumer factories.
        assertEquals(CurrentPriority.NORMAL,
                CurrentConsumer.of("intake").getPriority());
        assertEquals(CurrentPriority.CRITICAL,
                CurrentConsumer.critical("drive", 12).getPriority());
        assertEquals(12.0,
                CurrentConsumer.critical("drive", 12).getMaxAmps(), 1e-9);
        assertEquals(CurrentPriority.HIGH,
                CurrentConsumer.high("shooter").getPriority());
        assertEquals(CurrentPriority.LOW,
                CurrentConsumer.low("leds").getPriority());
        assertEquals(CurrentPriority.SHEDDABLE,
                CurrentConsumer.sheddable("bling").getPriority());

        // Config thresholds factory.
        BrownoutConfig config = BrownoutConfig.of(11.8, 10.8);
        assertEquals(11.8, config.getWarnVoltage(), 1e-9);
        assertEquals(10.8, config.getCriticalVoltage(), 1e-9);

        // Budget registration without building consumers first.
        CurrentBudget budget = new CurrentBudget(20.0)
                .withReserveAmps(2.0)
                .register("drive", CurrentPriority.CRITICAL, 12.0)
                .registerWithFloor("shooter", CurrentPriority.HIGH, 1.5)
                .register("intake", CurrentPriority.NORMAL);
        assertEquals(18.0, budget.effectiveBudgetAmps(), 1e-9);
        assertTrue(budget.isRegistered("shooter"));
        assertEquals(20.0, budget.withBudgetAmps(20.0)
                .getBudgetAmps(), 1e-9);

        // Scheduler every-loop defaults and chainable caps.
        AtomicInteger runs = new AtomicInteger();
        HardwareScheduler scheduler = new HardwareScheduler()
                .withMaxTasksPerLoop(4)
                .withTimeBudgetMillis(5)
                .read("encoders", runs::incrementAndGet)
                .write("servos", () -> { })
                .task("logging", () -> { })
                .oneShot("later", 1, runs::incrementAndGet);
        scheduler.runDue();
        assertEquals(1, runs.get());
        scheduler.runDue();
        assertEquals(3, runs.get()); // encoders again + one-shot

        // Profiler budget constructor and chainable setter.
        assertEquals(20.0, new LoopProfiler(20)
                .getLoopBudgetMillis(), 1e-9);
        assertEquals(15.0, new LoopProfiler()
                .withLoopBudgetMillis(15).getLoopBudgetMillis(), 1e-9);

        // Chainable brownout listener.
        BrownoutDetector detector = new BrownoutDetector(fastBrownout())
                .listener(event -> { });
        detector.update(10.0);
        assertEquals(BrownoutState.CRITICAL, detector.getState());

        // Write channel / coalescer kind factories.
        List<Double> written = new ArrayList<>();
        assertEquals(WriteKind.MOTOR,
                WriteChannel.motor("fl", written::add).getKind());
        WriteCoalescer writes = new WriteCoalescer()
                .motor("fl", "control", written::add)
                .servo("claw", written::add)
                .crServo("intake", written::add)
                .parallelize(true, false);
        assertFalse(writes.isParallelizeServos());
        writes.queue("fl", 0.5);
        writes.flush();
        assertEquals(1, written.size());

        // Bulk hub alias and getOr fallback.
        BulkReadCache reads = new BulkReadCache()
                .hub("control", () -> { });
        BulkReadCache.CachedValue<Integer> ticks =
                reads.register("control", "ticks", () -> 7);
        assertEquals(-1, (int) ticks.getOr(-1));
        reads.refresh();
        assertEquals(7, (int) ticks.getOr(-1));
    }
}
