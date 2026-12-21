package com.rmsftc.utils.health;

import com.rmsftc.utils.logger.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreflightTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    @Test
    void allPassIsReady() {
        Preflight preflight = new Preflight(new FakeClock())
                .add(HealthChecks.batteryVoltage(() -> 12.6))
                .add(HealthChecks.booleanCheck("camera", () -> true,
                        "connected", "not connected"));
        PreflightReport report = preflight.runAll();
        assertTrue(report.isReady());
        assertEquals(HealthStatus.PASS, report.getOverallStatus());
        assertEquals(2, report.getPassCount());
        assertTrue(report.summary().contains("READY"), report.summary());
        assertEquals(report, preflight.getLastReport());
        assertEquals("power", report.result("battery").getCategory());
    }

    @Test
    void requiredFailureBenchesAndNamesTheBlocker() {
        Preflight preflight = new Preflight(new FakeClock())
                .add(HealthChecks.batteryVoltage(() -> 10.9))
                .add(HealthChecks.booleanCheck("camera", () -> true, "ok", "no"));
        PreflightReport report = preflight.runAll();
        assertFalse(report.isReady());
        assertEquals(HealthStatus.FAIL, report.getOverallStatus());
        assertTrue(report.summary().contains("NOT READY — battery"), report.summary());
        assertEquals(1, report.problems().size());
        assertTrue(report.result("battery").line().contains("10.90 V"),
                report.result("battery").line());
    }

    @Test
    void warnAndOptionalFailureStillReady() {
        Preflight preflight = new Preflight(new FakeClock())
                .add(HealthChecks.batteryVoltage(() -> 11.8))
                .add(HealthChecks.optional(HealthChecks.booleanCheck("leds",
                        () -> false, "connected", "not connected")));
        PreflightReport report = preflight.runAll();
        assertTrue(report.isReady(), report.summary());
        assertEquals(HealthStatus.WARN, report.getOverallStatus());
        assertEquals(1, report.getWarnCount());
        assertEquals(1, report.getFailCount());
    }

    @Test
    void throwingAndNullChecksFailWithoutHidingTheRest() {
        Preflight preflight = new Preflight(new FakeClock())
                .add(HealthChecks.of("boom", () -> {
                    throw new IllegalStateException("sensor unplugged");
                }))
                .add(HealthChecks.of("nuller", () -> null))
                .add(HealthChecks.booleanCheck("fine", () -> true, "ok", "no"));
        PreflightReport report = preflight.runAll();
        assertEquals(3, report.getResults().size());
        assertEquals(HealthStatus.FAIL, report.result("boom").getStatus());
        assertTrue(report.result("boom").getMessage().contains("sensor unplugged"));
        assertEquals(HealthStatus.FAIL, report.result("nuller").getStatus());
        assertEquals(HealthStatus.PASS, report.result("fine").getStatus());
        assertFalse(report.isReady());
    }

    @Test
    void disabledChecksSkipAndAllSkippedIsNotReady() {
        AtomicBoolean ran = new AtomicBoolean();
        Preflight preflight = new Preflight(new FakeClock())
                .add(HealthChecks.of("camera", () -> {
                    ran.set(true);
                    return CheckResult.pass("camera", "ok");
                }));
        preflight.setEnabled("camera", false);
        PreflightReport report = preflight.runAll();
        assertFalse(ran.get());
        assertEquals(HealthStatus.SKIPPED, report.result("camera").getStatus());
        assertEquals(HealthStatus.UNKNOWN, report.getOverallStatus());
        assertFalse(report.isReady());

        preflight.setEnabled("camera", true);
        assertTrue(preflight.runAll().isReady());
        assertThrows(IllegalArgumentException.class,
                () -> preflight.setEnabled("nope", true));
    }

    @Test
    void emptyPreflightIsUnknownAndNotReady() {
        PreflightReport report = new Preflight(new FakeClock()).runAll();
        assertEquals(HealthStatus.UNKNOWN, report.getOverallStatus());
        assertFalse(report.isReady());
        assertTrue(report.summary().contains("no checks"), report.summary());
    }

    @Test
    void duplicateNamesThrowAndReplaceSwaps() {
        Preflight preflight = new Preflight(new FakeClock())
                .add(HealthChecks.booleanCheck("camera", () -> true, "ok", "no"));
        assertThrows(IllegalStateException.class, () -> preflight.add(
                HealthChecks.booleanCheck("camera", () -> false, "ok", "no")));
        preflight.addOrReplace(
                HealthChecks.booleanCheck("camera", () -> false, "ok", "no"));
        assertEquals(HealthStatus.FAIL, preflight.runAll().result("camera").getStatus());
        assertTrue(preflight.remove("camera"));
        assertFalse(preflight.remove("camera"));
        assertEquals(0, preflight.size());
    }

    @Test
    void thresholdFactoriesClassifyReadings() {
        assertEquals(HealthStatus.PASS, run(HealthChecks.atLeast(
                "v", () -> 12.0, 12.0, 11.0, "V")));
        assertEquals(HealthStatus.WARN, run(HealthChecks.atLeast(
                "v", () -> 11.5, 12.0, 11.0, "V")));
        assertEquals(HealthStatus.FAIL, run(HealthChecks.atLeast(
                "v", () -> 10.0, 12.0, 11.0, "V")));
        assertEquals(HealthStatus.FAIL, run(HealthChecks.atLeast(
                "v", () -> Double.NaN, 12.0, 11.0, "V")));
        assertEquals(HealthStatus.WARN, run(HealthChecks.atMost(
                "amps", () -> 15.0, 12.0, 20.0, "A")));
        assertEquals(HealthStatus.FAIL, run(HealthChecks.atMost(
                "amps", () -> 25.0, 12.0, 20.0, "A")));
        assertEquals(HealthStatus.PASS, run(HealthChecks.inRange(
                "arm", () -> 45.0, 0, 90, 5, "deg")));
        assertEquals(HealthStatus.WARN, run(HealthChecks.inRange(
                "arm", () -> 88.0, 0, 90, 5, "deg")));
        assertEquals(HealthStatus.FAIL, run(HealthChecks.inRange(
                "arm", () -> 120.0, 0, 90, 5, "deg")));
        assertThrows(IllegalArgumentException.class,
                () -> HealthChecks.atLeast("v", () -> 1, 11.0, 12.0, "V"));
        assertThrows(IllegalArgumentException.class,
                () -> HealthChecks.atMost("a", () -> 1, 20.0, 12.0, "A"));
    }

    private static HealthStatus run(HealthCheck check) {
        try {
            return check.run().getStatus();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void valueAndPresenceChecks() {
        AtomicReference<String> alliance = new AtomicReference<>("RED");
        Preflight preflight = new Preflight(new FakeClock())
                .add(HealthChecks.valueEquals("alliance", alliance::get, "RED"))
                .add(HealthChecks.notNull("imu", () -> null, "IMU not found"));
        PreflightReport report = preflight.runAll();
        assertEquals(HealthStatus.PASS, report.result("alliance").getStatus());
        assertEquals(HealthStatus.FAIL, report.result("imu").getStatus());
        alliance.set("BLUE");
        assertTrue(preflight.runOne("alliance").getMessage().contains("BLUE"));
        assertThrows(IllegalArgumentException.class, () -> preflight.runOne("nope"));
    }

    @Test
    void durationsAndTimestampsComeFromTheClock() {
        FakeClock clock = new FakeClock();
        Preflight preflight = new Preflight(clock)
                .add(HealthChecks.of("slow", () -> {
                    clock.advanceMillis(7);
                    return CheckResult.pass("slow", "ok");
                }));
        PreflightReport report = preflight.runAll();
        assertEquals(7.0, report.result("slow").getDurationMillis(), 0.001);
        assertEquals(7.0, report.getDurationMillis(), 0.001);
        assertEquals(clock.nanos(), report.getTimestampNanos());
    }

    @Test
    void runCategoryRunsOnlyThatCategory() {
        Preflight preflight = new Preflight(new FakeClock())
                .add(HealthChecks.batteryVoltage(() -> 12.6))
                .add(HealthChecks.booleanCheck("camera", () -> false, "ok", "no"));
        PreflightReport power = preflight.runCategory("power");
        assertEquals(1, power.getResults().size());
        assertTrue(power.isReady());
        assertNull(preflight.getLastReport());
    }

    @Test
    void faultWiringRaisesAndClearsWithResults() {
        HealthFaultRegistry faults = new HealthFaultRegistry(new FakeClock(), false);
        AtomicBoolean cameraOk = new AtomicBoolean(false);
        Preflight preflight = new Preflight(new FakeClock())
                .add(HealthChecks.booleanCheck("camera", cameraOk::get,
                        "connected", "not connected"))
                .add(HealthChecks.batteryVoltage(() -> 11.8));
        preflight.setFaultRegistry(faults);

        preflight.runAll();
        HealthFault camera = faults.getFault("preflight:camera");
        assertNotNull(camera);
        assertTrue(camera.isActive());
        assertEquals(FaultSeverity.CRITICAL, camera.getSeverity());
        assertEquals(FaultSeverity.WARNING,
                faults.getFault("preflight:battery").getSeverity());

        cameraOk.set(true);
        preflight.runAll();
        assertFalse(faults.isActive("preflight:camera"));
        assertTrue(faults.isActive("preflight:battery"));
    }

    @Test
    void statusWorstIgnoresSkipped() {
        assertEquals(HealthStatus.PASS,
                HealthStatus.worst(HealthStatus.SKIPPED, HealthStatus.PASS));
        assertEquals(HealthStatus.SKIPPED,
                HealthStatus.worst(HealthStatus.SKIPPED, HealthStatus.SKIPPED));
        assertEquals(HealthStatus.FAIL,
                HealthStatus.worst(HealthStatus.WARN, HealthStatus.FAIL));
        assertEquals(HealthStatus.UNKNOWN, HealthStatus.worstOf(
                java.util.Collections.<HealthStatus>emptyList()));
    }
}
