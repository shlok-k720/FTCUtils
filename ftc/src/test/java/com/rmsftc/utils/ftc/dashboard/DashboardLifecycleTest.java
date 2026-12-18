package com.rmsftc.utils.ftc.dashboard;

import org.firstinspires.ftc.robotcore.external.Telemetry;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lifecycle races: per-port takeover, concurrent start/stop, and
 * telemetry action re-entrancy.
 */
class DashboardLifecycleTest {

    private static int freePort() throws Exception {
        try (ServerSocket probe = new ServerSocket(0)) {
            return probe.getLocalPort();
        }
    }

    @Test
    void takeoverStopsOnlyTheDashboardOnThatPort() throws Exception {
        int portA = freePort();
        int portB = freePort();
        UtilDashboard a = new UtilDashboard().port(portA).broadcastIntervalMs(0).start();
        UtilDashboard b = new UtilDashboard().port(portB).broadcastIntervalMs(0).start();
        UtilDashboard c = new UtilDashboard().port(portA).broadcastIntervalMs(0);
        try {
            assertTrue(a.isRunning());
            assertTrue(b.isRunning());

            // Third dashboard on A's port: A is taken over, B (other
            // port) keeps serving.
            c.start();
            assertTrue(c.isRunning());
            assertEquals(portA, c.getPort());
            assertFalse(a.isRunning());
            assertTrue(b.isRunning());

            // Stopping the stale A must not disturb its successor C.
            a.stop();
            assertTrue(c.isRunning());
            assertTrue(b.isRunning());
        } finally {
            c.stop();
            b.stop();
            a.stop();
        }
    }

    @Test
    void concurrentStartsOnSamePortLeaveExactlyOneRunning() throws Exception {
        int port = freePort();
        List<UtilDashboard> dashboards = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            dashboards.add(new UtilDashboard().port(port).broadcastIntervalMs(0));
        }
        ExecutorService pool = Executors.newFixedThreadPool(dashboards.size());
        try {
            CountDownLatch gate = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (UtilDashboard dashboard : dashboards) {
                futures.add(pool.submit(() -> {
                    gate.await();
                    dashboard.start();
                    return null;
                }));
            }
            gate.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
            int running = 0;
            for (UtilDashboard dashboard : dashboards) {
                if (dashboard.isRunning()) {
                    running++;
                    assertEquals(port, dashboard.getPort());
                }
            }
            assertEquals(1, running);
        } finally {
            pool.shutdownNow();
            for (UtilDashboard dashboard : dashboards) {
                dashboard.stop();
            }
        }
    }

    @Test
    void concurrentStartStopOnSameDashboardEndsConsistent() throws Exception {
        int port = freePort();
        UtilDashboard dashboard =
                new UtilDashboard().port(port).broadcastIntervalMs(0);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch gate = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                final boolean start = i % 2 == 0;
                futures.add(pool.submit(() -> {
                    gate.await();
                    if (start) {
                        dashboard.start();
                    } else {
                        dashboard.stop();
                    }
                    return null;
                }));
            }
            gate.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
            // Whatever order the transitions serialized in, the state
            // is one of the two sequential outcomes — and a following
            // start/stop pair behaves normally (no wedged registry or
            // half-bound port).
            dashboard.stop();
            assertFalse(dashboard.isRunning());
            dashboard.start();
            assertTrue(dashboard.isRunning());
            assertEquals(port, dashboard.getPort());
        } finally {
            pool.shutdownNow();
            dashboard.stop();
        }
    }

    @Test
    void telemetryActionCallingUpdateDoesNotRecurse() {
        DashboardTelemetry capture = new DashboardTelemetry();
        Telemetry telemetry = capture.asTelemetry();
        AtomicInteger runs = new AtomicInteger();
        telemetry.addAction(() -> {
            runs.incrementAndGet();
            telemetry.addData("fromAction", runs.get());
            // Re-entrant update: must no-op, not recurse.
            telemetry.update();
            capture.update();
        });
        telemetry.addData("frame", 1);
        assertTrue(telemetry.update());
        assertEquals(1, runs.get());
        // One publish only, and it includes the action's data.
        assertEquals(1, capture.updateSeq());
        assertEquals("1", capture.lines().get("fromAction"));
        assertEquals("1", capture.lines().get("frame"));
    }

    @Test
    void telemetryActionErrorDoesNotPreventPublishOrLaterActions() {
        DashboardTelemetry capture = new DashboardTelemetry();
        Telemetry telemetry = capture.asTelemetry();
        AtomicInteger laterRuns = new AtomicInteger();
        telemetry.addAction(() -> {
            throw new AssertionError("boom");
        });
        telemetry.addAction(() -> {
            laterRuns.incrementAndGet();
            telemetry.addData("afterError", true);
        });
        telemetry.addData("frame", 2);
        assertTrue(telemetry.update());
        assertEquals(1, laterRuns.get());
        assertEquals("2", capture.lines().get("frame"));
        assertEquals("true", capture.lines().get("afterError"));
        assertEquals(1, capture.updateSeq());
    }

    @Test
    void wrappedTelemetryActionCallingUpdateDoesNotRecurse() {
        DashboardTelemetry capture = new DashboardTelemetry();
        // Fake real telemetry that runs its actions during update(),
        // like the SDK does.
        List<Runnable> realActions = new ArrayList<>();
        AtomicInteger realUpdates = new AtomicInteger();
        Telemetry real = (Telemetry) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{Telemetry.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        switch (method.getName()) {
                            case "addAction":
                                realActions.add((Runnable) args[0]);
                                return new Object();
                            case "update":
                                realUpdates.incrementAndGet();
                                for (Runnable action
                                        : new ArrayList<>(realActions)) {
                                    action.run();
                                }
                                return true;
                            case "isAutoClear":
                                return true;
                            default:
                                if (method.getReturnType() == boolean.class) {
                                    return true;
                                }
                                if (method.getReturnType() == int.class) {
                                    return 0;
                                }
                                if (method.getReturnType() == String.class) {
                                    return "";
                                }
                                return null;
                        }
                    }
                });
        Telemetry telemetry = capture.wrap(real);
        AtomicInteger runs = new AtomicInteger();
        telemetry.addAction(() -> {
            runs.incrementAndGet();
            telemetry.addData("fromAction", runs.get());
            telemetry.update();
        });
        telemetry.addData("frame", 3);
        assertTrue(telemetry.update());
        assertEquals(1, runs.get());
        assertEquals(1, realUpdates.get());
        assertEquals(1, capture.updateSeq());
        assertEquals("1", capture.lines().get("fromAction"));
        assertEquals("3", capture.lines().get("frame"));
    }

    @Test
    void opModeControlCanBeSubstitutedForSimulatorAndTests() {
        UtilDashboard dashboard = new UtilDashboard();
        assertNotNull(dashboard.ftcOpModes());

        OpModeControl fake = new OpModeControl() {
            @Override public List<String> opModeNames() {
                return java.util.Collections.singletonList("Sim TeleOp");
            }
            @Override public String activeName() { return "Sim TeleOp"; }
            @Override public String state() { return "running"; }
            @Override public boolean init(String name) { return true; }
            @Override public boolean start() { return true; }
            @Override public boolean stop() { return true; }
        };
        assertSame(dashboard, dashboard.opModeControl(fake));
        assertSame(fake, dashboard.opModes());
        assertNull(dashboard.ftcOpModes());

        // Null restores the default FTC control.
        dashboard.opModeControl(null);
        assertNotNull(dashboard.ftcOpModes());
        assertSame(dashboard.ftcOpModes(), dashboard.opModes());
    }
}
