package com.rmsftc.utils.ftc.daemons;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.rmsftc.utils.test.FakeClock;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

class DaemonsTest {
    @BeforeEach
    void setUp() {
        Daemons.resetForTest();
        Clock.resetInstance();
    }

    @AfterEach
    void tearDown() {
        Daemons.resetForTest();
        Clock.resetInstance();
    }

    private static void await(String what, java.util.function.BooleanSupplier condition)
            throws InterruptedException {
        long deadline = System.nanoTime() + 2_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("timed out waiting for " + what);
            }
            Thread.sleep(1L);
        }
    }

    @Test
    void identityDedupForDaemonAndLambda() {
        AtomicInteger ticks = new AtomicInteger();
        Daemon daemon = new Daemon() {
            @Override public void tick(DaemonContext context) {
                ticks.incrementAndGet();
            }
        };
        assertTrue(Daemons.register(daemon));
        assertFalse(Daemons.register(daemon));
        assertEquals(1, Daemons.registered().size());

        Consumer<DaemonContext> lambda = context -> ticks.incrementAndGet();
        Daemon handle = Daemons.register("lambda", lambda);
        assertSame(handle, Daemons.register("lambda", lambda));
        assertEquals(2, Daemons.registered().size());

        Daemons.tickOnce(0.005);
        assertEquals(2, ticks.get());
        assertTrue(Daemons.unregister(daemon));
        assertFalse(Daemons.unregister(daemon));
    }

    @Test
    void priorityOrderAndClockFirstExactlyOnce() {
        FakeClock fake = new FakeClock();
        Clock clock = new Clock(fake);
        Clock.setInstance(clock);
        // Registering the clock yourself must not double-tick it.
        Daemons.register(clock);

        List<String> order = new CopyOnWriteArrayList<>();
        Daemons.register("late", 10, context -> order.add("late"));
        Daemons.register("early", -10, context -> order.add("early"));
        Daemons.register("middle", 0, context -> {
            order.add("middle");
            // Clock already ticked this round.
            assertEquals(1L, clock.tickCount());
        });

        fake.add(1_000_000_000L);
        Daemons.tickOnce(0.005);
        assertEquals(Arrays.asList("early", "middle", "late"), order);
        assertEquals(1L, clock.tickCount());
        assertEquals(1.0, clock.nowSeconds(), 1e-12);
        assertEquals(0.0, clock.dtSeconds(), 0.0);

        fake.add(5_000_000L);
        Daemons.tickOnce(0.005);
        assertEquals(2L, clock.tickCount());
        assertEquals(0.005, clock.dtSeconds(), 1e-12);
        assertEquals(1.005, clock.nowSeconds(), 1e-12);
    }

    @Test
    void clockAgeAndStalenessWithFakeClock() {
        FakeClock fake = new FakeClock();
        Clock clock = new Clock(fake);
        Clock.setInstance(clock);
        assertTrue(clock.isStale());
        assertEquals(Double.POSITIVE_INFINITY, clock.ageSeconds(), 0.0);

        fake.set(2_000_000_000L);
        Daemons.tickOnce(0.005);
        assertEquals(0.0, clock.ageSeconds(), 1e-12);
        assertFalse(clock.isStale());

        fake.add(200_000_000L);
        assertEquals(0.2, clock.ageSeconds(), 1e-12);
        assertTrue(clock.isStale());
        assertTrue(clock.isStale(0.1));
        assertFalse(clock.isStale(0.5));
        // Snapshot does not move until the next daemon tick.
        assertEquals(2.0, clock.nowSeconds(), 1e-12);
    }

    @Test
    void failingDaemonDisabledAfterFiveAndOthersKeepTicking() {
        AtomicInteger goodTicks = new AtomicInteger();
        AtomicInteger badTicks = new AtomicInteger();
        Daemons.register("bad", context -> {
            badTicks.incrementAndGet();
            throw new RuntimeException("boom");
        });
        Daemons.register("good", context -> goodTicks.incrementAndGet());
        for (int i = 0; i < 8; i++) {
            Daemons.tickOnce(0.005);
        }
        assertEquals(Daemons.MAX_CONSECUTIVE_FAILURES, badTicks.get());
        assertEquals(8, goodTicks.get());
    }

    @Test
    void legacyExecuteDaemonStillTicks() {
        AtomicInteger ticks = new AtomicInteger();
        Daemon legacy = new Daemon() {
            @Override @Deprecated public void execute() {
                ticks.incrementAndGet();
            }
        };
        Daemons.register(legacy);
        Daemons.tickOnce(0.005);
        assertEquals(1, ticks.get());
    }

    @Test
    void backgroundThreadTicksAndStopHalts() throws Exception {
        AtomicInteger ticks = new AtomicInteger();
        List<Long> sessions = new CopyOnWriteArrayList<>();
        Daemons.register("counter", context -> {
            ticks.incrementAndGet();
            sessions.add(context.getSessionId());
        });
        assertFalse(Daemons.isRunning());
        Daemons.start(1L);
        assertTrue(Daemons.isRunning());
        Daemons.start(1L); // already running: no-op, no second thread
        await("daemon ticks", () -> ticks.get() >= 3);
        // Manual ticking alongside the thread would double-tick: guarded.
        assertThrows(IllegalStateException.class, () -> Daemons.tickOnce(0.005));
        Daemons.stop();
        assertFalse(Daemons.isRunning());
        int stoppedAt = ticks.get();
        Thread.sleep(20L);
        assertEquals(stoppedAt, ticks.get());
        // Clock ticked first each round, roughly once per counter tick.
        assertTrue(Clock.getInstance().tickCount() >= stoppedAt);
        assertTrue(sessions.stream().allMatch(id -> id.equals(sessions.get(0))));
    }

    @Test
    void startSessionCloseStopsAndStaleCloseDoesNot() throws Exception {
        AtomicInteger ticks = new AtomicInteger();
        Daemons.register("counter", context -> ticks.incrementAndGet());
        AutoCloseable first = Daemons.startSession(1L);
        await("first session ticks", () -> ticks.get() >= 2);
        first.close();
        assertFalse(Daemons.isRunning());

        AutoCloseable second = Daemons.startSession(1L);
        await("second session ticks", () -> ticks.get() >= 4);
        first.close(); // stale handle: must not stop the newer session
        assertTrue(Daemons.isRunning());
        second.close();
        assertFalse(Daemons.isRunning());
    }

    @Test
    void onStartOnStopAndSessionDtReset() throws Exception {
        List<String> events = new CopyOnWriteArrayList<>();
        List<Double> dts = new CopyOnWriteArrayList<>();
        Daemon daemon = new Daemon() {
            @Override public void tick(DaemonContext context) {
                dts.add(context.getDtSeconds());
            }
            @Override public void onStart() {
                events.add("start");
            }
            @Override public void onStop() {
                events.add("stop");
            }
        };
        Daemons.register(daemon);
        Daemons.start(1L);
        await("ticks", () -> dts.size() >= 3);
        Daemons.stop();
        assertEquals(Arrays.asList("start", "stop"), events);
        assertEquals(0.0, dts.get(0), 0.0);
        assertTrue(dts.get(1) > 0.0);

        // New session: dt resets to 0 on its first tick.
        dts.clear();
        Daemons.start(1L);
        await("second session ticks", () -> dts.size() >= 2);
        Daemons.stop();
        assertEquals(0.0, dts.get(0), 0.0);
    }

    @Test
    void invalidPeriodRejected() {
        assertThrows(IllegalArgumentException.class, () -> Daemons.start(0L));
        assertThrows(IllegalArgumentException.class, () -> Daemons.start(-5L));
        assertFalse(Daemons.isRunning());
    }

    @Test
    @SuppressWarnings("deprecation")
    void clockManagerDelegatesToClockInstance() {
        FakeClock fake = new FakeClock();
        ClockManager.setClock(fake);
        assertSame(fake, ClockManager.getClock());
        fake.set(3_000_000_000L);
        ClockManager.daemon(); // stopped: manual tick still works for legacy loops
        assertEquals(3.0, ClockManager.getTimeSeconds(), 1e-12);
        fake.add(5_000_000L);
        ClockManager.daemon();
        assertEquals(0.005, ClockManager.getDtSeconds(), 1e-12);
        ClockManager.reset();
        assertEquals(0.0, ClockManager.getDtSeconds(), 0.0);
    }

    @Test
    @SuppressWarnings("deprecation")
    void daemonManagerShimExecuteIsGuardedNoOp() {
        AtomicInteger ticks = new AtomicInteger();
        Daemons.register("counter", context -> ticks.incrementAndGet());
        List<com.rmsftc.utils.ftc.DaemonManager.RegisteredDaemon> snapshot =
                com.rmsftc.utils.ftc.DaemonManager.unmodifiable();
        assertEquals(1, snapshot.size());
        snapshot.get(0).daemon.execute();
        assertEquals(0, ticks.get());
        Daemons.tickOnce(0.005);
        assertEquals(1, ticks.get());
    }

    @Test
    void contextFields() {
        List<DaemonContext> seen = new ArrayList<>();
        Daemons.register("ctx", seen::add);
        Daemons.tickOnce(0.007);
        Daemons.tickOnce(0.007);
        assertEquals(0L, seen.get(0).getTickIndex());
        assertEquals(1L, seen.get(1).getTickIndex());
        assertEquals(0.007, seen.get(0).getDtSeconds(), 0.0);
        assertTrue(seen.get(0).getScheduledNanos() > 0L);
    }
}
