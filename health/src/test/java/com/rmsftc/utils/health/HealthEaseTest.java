package com.rmsftc.utils.health;

import com.rmsftc.utils.logger.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The ease-of-use surface: fluent {@link HealthSystem} registration,
 * default-message/threshold factory overloads, {@code addAll},
 * {@link HealthSystem#tick()}, and
 * {@link PreflightReport#problemLines()}. Everything here is
 * additive — the explicit forms keep working (covered by the other
 * health tests).
 */
class HealthEaseTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
        HealthSystem.resetShared();
    }

    private static CheckResult run(HealthCheck check) throws Exception {
        return check.run();
    }

    private static MonitorReading tick(HealthMonitor monitor) throws Exception {
        return monitor.update(1_000_000_000L);
    }

    @Test
    void fluentChainWiresWholeSystemAndTicks() {
        FakeClock clock = new FakeClock();
        AtomicReference<Double> voltage = new AtomicReference<>(12.6);
        AtomicBoolean cameraOk = new AtomicBoolean(true);
        HealthSystem health = new HealthSystem(clock, false)
                .registerFault("shooter-jam", FaultSeverity.CRITICAL,
                        "shooter", "Ball stuck at the ramp")
                .batteryCheck(voltage::get)
                .booleanCheck("camera", cameraOk::get, "not connected")
                .optionalBooleanCheck("leds", () -> false, "not connected")
                .batteryMonitor(voltage::get)
                .loopMonitor()
                .stallMonitor("shooter-stall", () -> 0.0, () -> 0.0, 200);

        assertEquals(3, health.preflight().size());
        assertEquals(3, health.monitors().size());
        assertEquals(FaultSeverity.CRITICAL,
                health.faults().getDefinition("shooter-jam").getSeverity());

        PreflightReport report = health.runPreflight();
        assertTrue(report.isReady(), report.summary()); // LEDs only warn
        clock.advanceMillis(10);
        String line = health.tick();
        assertTrue(line.contains("ready"), line);
        assertEquals(HealthStatus.WARN, health.overallStatus()); // optional LEDs

        cameraOk.set(false);
        assertFalse(health.runPreflight().isReady());
        assertTrue(health.faults().isActive("preflight:camera"));
        assertTrue(health.tick().contains("NOT ready"), health.summary());
    }

    @Test
    void fluentChainReturnsSameSystemAndRejectsDuplicates() {
        HealthSystem health = new HealthSystem(new FakeClock(), false);
        assertSame(health, health.booleanCheck("camera", () -> true));
        assertSame(health, health.addMonitor(Monitors.booleanMonitor("live", () -> true)));
        assertThrows(IllegalStateException.class,
                () -> health.booleanCheck("camera", () -> true));
        assertThrows(IllegalStateException.class,
                () -> health.addMonitors(Monitors.booleanMonitor("live", () -> true)));
    }

    @Test
    void checkAndOptionalCheckTakeCallables() {
        HealthSystem health = new HealthSystem(new FakeClock(), false)
                .check("alliance", () -> CheckResult.pass("alliance", "RED"))
                .optionalCheck("leds", () -> CheckResult.fail("leds", "dark"));
        PreflightReport report = health.runPreflight();
        assertTrue(report.isReady(), report.summary());
        assertEquals(HealthStatus.WARN, report.getOverallStatus());
    }

    @Test
    void addAllRegistersVarargs() {
        Preflight preflight = new Preflight().addAll(
                HealthChecks.booleanCheck("a", () -> true),
                HealthChecks.booleanCheck("b", () -> true));
        MonitorRegistry monitors = new MonitorRegistry().addAll(
                Monitors.booleanMonitor("a", () -> true),
                Monitors.loopTime());
        HealthSystem health = new HealthSystem(new FakeClock(), false)
                .addChecks(HealthChecks.booleanCheck("x", () -> true))
                .addMonitors(Monitors.booleanMonitor("x", () -> true));
        assertEquals(2, preflight.size());
        assertEquals(2, monitors.size());
        assertEquals(1, health.preflight().size());
        assertEquals(1, health.monitors().size());
    }

    @Test
    void defaultMessagesAndOptionalBoolean() throws Exception {
        assertEquals("ok", run(HealthChecks.booleanCheck("c", () -> true)).getMessage());
        assertEquals("failed",
                run(HealthChecks.booleanCheck("c", () -> false)).getMessage());
        assertEquals("not connected", run(HealthChecks.booleanCheck(
                "c", () -> false, "not connected")).getMessage());
        assertEquals(HealthStatus.WARN,
                run(HealthChecks.booleanWarnCheck("c", () -> false)).getStatus());
        assertEquals("dim", run(HealthChecks.booleanWarnCheck(
                "c", () -> false, "dim")).getMessage());

        HealthCheck optional = HealthChecks.optionalBooleanCheck("leds", () -> false);
        assertFalse(optional.required());
        assertEquals(HealthStatus.FAIL, run(optional).getStatus());

        assertEquals("missing",
                run(HealthChecks.notNull("cam", () -> null)).getMessage());
        assertEquals(HealthStatus.PASS,
                run(HealthChecks.notNull("cam", Object::new)).getStatus());
    }

    @Test
    void unitlessThresholdDefaults() throws Exception {
        assertEquals(HealthStatus.WARN,
                run(HealthChecks.atLeast("v", () -> 11.5, 12, 11)).getStatus());
        assertEquals(HealthStatus.FAIL,
                run(HealthChecks.atMost("a", () -> 20, 15, 18)).getStatus());
        assertEquals(HealthStatus.PASS,
                run(HealthChecks.inRange("arm", () -> 5, 0, 10)).getStatus());
        assertEquals(HealthStatus.WARN,
                tick(Monitors.lowThreshold("v", () -> 11.5, 12, 11)).getStatus());
        assertEquals(HealthStatus.FAIL,
                tick(Monitors.highThreshold("a", () -> 20, 15, 18)).getStatus());
        assertEquals(HealthStatus.FAIL,
                tick(Monitors.range("arm", () -> 11, 0, 10)).getStatus());
        assertEquals(HealthStatus.WARN,
                tick(Monitors.range("arm", () -> 9.5, 0, 10, 1)).getStatus());
    }

    @Test
    void monitorFactoryDefaults() throws Exception {
        // Current: warn above 15 A, fail above 18 A, named "current".
        assertEquals("current", Monitors.currentDraw(() -> 10).name());
        assertEquals(HealthStatus.PASS, tick(Monitors.currentDraw(() -> 10)).getStatus());
        assertEquals(HealthStatus.WARN, tick(Monitors.currentDraw(() -> 16)).getStatus());
        assertEquals(HealthStatus.FAIL, tick(Monitors.currentDraw(() -> 19)).getStatus());
        assertEquals("total", Monitors.currentDraw("total", () -> 10).name());

        assertEquals("failed",
                tick(Monitors.booleanMonitor("c", () -> false)).getMessage());
        assertEquals("dropped", tick(Monitors.booleanMonitor(
                "c", () -> false, "dropped")).getMessage());
        assertEquals(HealthStatus.WARN,
                tick(Monitors.booleanWarnMonitor("c", () -> false)).getStatus());
        assertEquals("dim", tick(Monitors.booleanWarnMonitor(
                "c", () -> false, "dim")).getMessage());

        // Freshness defaults: warn past 0.25 s, fail past 1 s.
        long now = 10_000_000_000L;
        assertEquals(HealthStatus.PASS,
                Monitors.stale("frame", () -> now).update(now).getStatus());
        assertEquals(HealthStatus.WARN, Monitors.stale("frame",
                () -> now - 500_000_000L).update(now).getStatus());
        assertEquals(HealthStatus.FAIL, Monitors.stale("frame",
                () -> now - 2_000_000_000L).update(now).getStatus());
        assertEquals(HealthStatus.FAIL,
                tick(Monitors.age("frame", () -> 2.0)).getStatus());
    }

    @Test
    void loopAndStallFactoryDefaults() throws Exception {
        LoopMonitor loop = Monitors.loopTime();
        assertEquals("loop", loop.name());
        assertEquals(LoopMonitor.DEFAULT_WARN_MILLIS, loop.getWarnMillis());
        assertEquals(LoopMonitor.DEFAULT_FAIL_MILLIS, loop.getFailMillis());
        assertEquals(10, Monitors.loopTime(10, 20).getWarnMillis());
        assertEquals("main", Monitors.loopTime("main", 10, 20).name());
        assertEquals("loop", new LoopMonitor().name());
        assertEquals(20, new LoopMonitor(10, 20).getFailMillis());

        // Stall: commanded, not moving, past the 1.5 s fail default.
        AtomicReference<Double> power = new AtomicReference<>(0.0);
        StallMonitor stall = Monitors.stall("intake", power::get, () -> 0.0, 100);
        assertEquals(HealthStatus.PASS, stall.update(1_000_000_000L).getStatus());
        power.set(0.9);
        stall.update(1_000_000_000L);
        assertEquals(HealthStatus.FAIL, stall.update(3_000_000_000L).getStatus());
        assertEquals("intake", Monitors.stall("intake", () -> 0.0, () -> 0.0).name());
    }

    @Test
    void registerOverloadsSkipFaultDefinition() {
        HealthFaultRegistry faults = new HealthFaultRegistry(new FakeClock(), false)
                .register("jam", FaultSeverity.CRITICAL)
                .register("dim", FaultSeverity.WARNING, "leds", "LED strip dark");
        assertEquals(FaultSeverity.CRITICAL, faults.getDefinition("jam").getSeverity());
        assertEquals("leds", faults.getDefinition("dim").getSource());
        assertEquals("LED strip dark", faults.getDefinition("dim").getDescription());
    }

    @Test
    void problemLinesAreSummaryPlusProblemsOnly() {
        PreflightReport report = new Preflight().addAll(
                HealthChecks.booleanCheck("camera", () -> true),
                HealthChecks.optionalBooleanCheck("leds", () -> false, "dark"),
                HealthChecks.booleanCheck("battery-ok", () -> false, "flat"))
                .runAll();
        List<String> lines = report.problemLines();
        assertEquals(3, lines.size(), lines.toString());
        assertEquals(report.summary(), lines.get(0));
        assertTrue(lines.get(1).startsWith("  "), lines.get(1));
        assertTrue(lines.toString().contains("leds"), lines.toString());
        assertFalse(lines.toString().contains("camera"), lines.toString());
    }

    @Test
    void tickAtExplicitTimestamp() {
        HealthSystem health = new HealthSystem(new FakeClock(), false)
                .booleanCheck("camera", () -> true)
                .batteryMonitor(() -> 12.6);
        health.runPreflight();
        String line = health.tick(2_000_000_000L);
        assertEquals(health.summary(), line);
        assertEquals(1, health.monitors().getReadings().size());
    }
}
