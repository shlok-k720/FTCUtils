package com.rmsftc.utils.power;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HardwareSchedulerTest {

    @Test
    void periodAndPhase() {
        HardwareScheduler s = new HardwareScheduler(new FakeClock());
        AtomicInteger every = new AtomicInteger();
        AtomicInteger third = new AtomicInteger();
        s.read("every", 1, every::incrementAndGet);
        s.register("third", TaskKind.READ, 3, 0, 0,
                third::incrementAndGet);
        for (int i = 0; i < 9; i++) {
            s.runDue();
        }
        assertEquals(9, every.get());
        assertEquals(3, third.get()); // loops 0, 3, 6
        assertEquals(9, s.getLoopIndex());
    }

    @Test
    void autoPhaseStaggersSamePeriodTasks() {
        HardwareScheduler s = new HardwareScheduler(new FakeClock());
        List<String> order = new ArrayList<>();
        s.read("a", 3, () -> order.add("a"));
        s.read("b", 3, () -> order.add("b"));
        s.read("c", 3, () -> order.add("c"));
        assertEquals(0, s.getTask("a").getPhase());
        assertEquals(1, s.getTask("b").getPhase());
        assertEquals(2, s.getTask("c").getPhase());
        for (int i = 0; i < 3; i++) {
            ScheduleResult r = s.runDue();
            assertEquals(1, r.getRan().size(), "one per loop: " + r);
        }
        assertEquals(Arrays.asList("a", "b", "c"), order);
    }

    @Test
    void readsRunBeforeWritesPriorityOverrides() {
        HardwareScheduler s = new HardwareScheduler(new FakeClock());
        List<String> order = new ArrayList<>();
        s.write("write", 1, () -> order.add("write"));
        s.read("read", 1, () -> order.add("read"));
        s.register("urgent-write", TaskKind.WRITE, 1, 0, 10,
                () -> order.add("urgent-write"));
        s.runDue();
        assertEquals(Arrays.asList("urgent-write", "read", "write"),
                order);
    }

    @Test
    void maxTasksPerLoopDefersAndCatchesUp() {
        HardwareScheduler s = new HardwareScheduler(new FakeClock());
        s.setMaxTasksPerLoop(2);
        List<String> ran = new ArrayList<>();
        s.read("a", 1, () -> ran.add("a"));
        s.read("b", 1, () -> ran.add("b"));
        s.read("c", 1, () -> ran.add("c"));
        ScheduleResult first = s.runDue();
        assertEquals(2, first.getRan().size());
        assertEquals(1, first.getDeferred().size());
        String deferred = first.getDeferred().get(0);
        // Deferred task is most overdue next loop, so it runs first
        // (subject to priority/kind ties) and nothing starves.
        for (int i = 0; i < 6; i++) {
            s.runDue();
        }
        assertTrue(s.getTask(deferred).getRunCount() >= 3);
        assertTrue(s.getTotalDeferred() > 0);
        for (ScheduledTaskStats t : s.snapshot()) {
            assertTrue(t.getRunCount() > 0, t.getName() + " starved");
        }
    }

    @Test
    void timeBudgetDefersAfterFirstTask() {
        FakeClock clock = new FakeClock();
        HardwareScheduler s = new HardwareScheduler(clock);
        s.setTimeBudgetMillis(5);
        s.read("slow", 1, () -> clock.advanceMillis(10));
        s.read("later", 1, () -> { });
        ScheduleResult r = s.runDue();
        assertEquals(Arrays.asList("slow"), r.getRan());
        assertEquals(Arrays.asList("later"), r.getDeferred());
        assertEquals(10.0, s.getTask("slow").getMeanDurationMillis(),
                1e-9);
    }

    @Test
    void throwingTaskIsIsolatedAndCounted() {
        HardwareScheduler s = new HardwareScheduler(new FakeClock());
        AtomicInteger good = new AtomicInteger();
        s.read("bad", 1, () -> { throw new RuntimeException("x"); });
        s.read("good", 1, good::incrementAndGet);
        ScheduleResult r = s.runDue();
        assertEquals(1, good.get());
        assertEquals(Arrays.asList("bad"), r.getFailed());
        assertEquals(1, s.getTask("bad").getFailureCount());
        assertEquals(1, s.getTotalFailures());
    }

    @Test
    void oneShotRunsOnceAfterDelayAndFreesName() {
        HardwareScheduler s = new HardwareScheduler(new FakeClock());
        AtomicInteger runs = new AtomicInteger();
        s.oneShot("kick", TaskKind.WRITE, 2, runs::incrementAndGet);
        s.runDue();
        s.runDue();
        assertEquals(0, runs.get());
        s.runDue();
        assertEquals(1, runs.get());
        assertFalse(s.isRegistered("kick"));
        s.oneShot("kick", TaskKind.WRITE, 0, runs::incrementAndGet);
        s.runDue();
        assertEquals(2, runs.get());
    }

    @Test
    void disabledTasksDoNotRunOrAccumulate() {
        HardwareScheduler s = new HardwareScheduler(new FakeClock());
        AtomicInteger runs = new AtomicInteger();
        s.read("imu", 2, runs::incrementAndGet);
        s.setEnabled("imu", false);
        for (int i = 0; i < 4; i++) {
            s.runDue();
        }
        assertEquals(0, runs.get());
        assertEquals(0, s.getTask("imu").getDeferredCount());
        s.setEnabled("imu", true);
        for (int i = 0; i < 4; i++) {
            s.runDue();
        }
        assertEquals(2, runs.get());
        assertFalse(s.setEnabled("missing", true));
    }

    @Test
    void registerStaggeredSpreadsPhases() {
        HardwareScheduler s = new HardwareScheduler(new FakeClock());
        List<Runnable> bodies = Arrays.asList(() -> { }, () -> { },
                () -> { }, () -> { });
        s.registerStaggered(TaskKind.WRITE, 4,
                Arrays.asList("s1", "s2", "s3", "s4"), bodies);
        for (int i = 0; i < 4; i++) {
            assertEquals(1, s.runDue().getRan().size());
        }
    }

    @Test
    void resetRephasesAndDropsOneShots() {
        HardwareScheduler s = new HardwareScheduler(new FakeClock());
        s.read("a", 2, () -> { });
        s.oneShot("once", TaskKind.OTHER, 5, () -> { });
        s.runDue();
        s.runDue();
        s.reset();
        assertEquals(0, s.getLoopIndex());
        assertNull(s.getTask("once"));
        assertEquals(0, s.getTask("a").getRunCount());
        assertEquals(Arrays.asList("a"), s.runDue().getRan());
    }

    @Test
    void validation() {
        HardwareScheduler s = new HardwareScheduler(new FakeClock());
        assertThrows(IllegalArgumentException.class,
                () -> s.read("x", 0, () -> { }));
        s.read("x", 1, () -> { });
        assertThrows(IllegalArgumentException.class,
                () -> s.read("x", 1, () -> { }));
        assertThrows(IllegalArgumentException.class,
                () -> s.setMaxTasksPerLoop(-1));
    }
}
