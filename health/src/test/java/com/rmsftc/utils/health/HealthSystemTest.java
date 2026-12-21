package com.rmsftc.utils.health;

import com.rmsftc.utils.logger.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HealthSystemTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
        HealthSystem.resetShared();
    }

    private static HealthSystem isolated(FakeClock clock) {
        return new HealthSystem(clock, false);
    }

    @Test
    void unexaminedRobotIsUnknownAndNotReady() {
        HealthSystem health = isolated(new FakeClock());
        assertEquals(HealthStatus.UNKNOWN, health.overallStatus());
        assertFalse(health.isReady());
        assertTrue(health.summary().contains("NOT ready"), health.summary());
    }

    @Test
    void fullPictureFromPreflightMonitorsAndFaults() {
        FakeClock clock = new FakeClock();
        AtomicReference<Double> voltage = new AtomicReference<>(12.6);
        AtomicBoolean cameraOk = new AtomicBoolean(true);
        HealthSystem health = isolated(clock);
        health.preflight()
                .add(HealthChecks.batteryVoltage(voltage::get))
                .add(HealthChecks.booleanCheck("camera", cameraOk::get,
                        "connected", "not connected"));
        health.monitors()
                .add(Monitors.batteryVoltage(voltage::get))
                .add(new LoopMonitor("loop", 25, 50));

        assertTrue(health.runPreflight().isReady());
        clock.advanceMillis(10);
        health.updateMonitors();
        clock.advanceMillis(10);
        health.updateMonitors();
        assertEquals(HealthStatus.PASS, health.overallStatus());
        assertTrue(health.isReady(), health.summary());

        // Battery sags mid-match: monitor warns, readiness holds.
        voltage.set(11.7);
        health.updateMonitors();
        assertEquals(HealthStatus.WARN, health.overallStatus());
        assertTrue(health.isReady(), health.summary());

        // Camera drops and preflight re-runs: critical fault, not ready.
        cameraOk.set(false);
        health.runPreflight();
        assertEquals(HealthStatus.FAIL, health.overallStatus());
        assertFalse(health.isReady());
        assertTrue(health.faults().isActive("preflight:camera"));
        assertTrue(health.lines().toString().contains("preflight:camera"),
                health.lines().toString());

        // Acknowledging the critical fault restores readiness only
        // once preflight itself passes again.
        health.faults().acknowledge("preflight:camera");
        assertFalse(health.isReady());
        cameraOk.set(true);
        voltage.set(12.6);
        health.runPreflight();
        health.updateMonitors();
        assertTrue(health.isReady(), health.summary());
        assertEquals(HealthStatus.PASS, health.overallStatus());
    }

    @Test
    void criticalFaultAloneBlocksReadiness() {
        HealthSystem health = isolated(new FakeClock());
        health.preflight().add(HealthChecks.booleanCheck("camera",
                () -> true, "ok", "no"));
        health.runPreflight();
        assertTrue(health.isReady());
        health.faults().raiseCritical("shooter-jam", "stuck");
        assertFalse(health.isReady());
        health.faults().acknowledge("shooter-jam");
        assertTrue(health.isReady(), health.summary());
        assertEquals(HealthStatus.WARN, health.overallStatus());
    }

    @Test
    void clearStateKeepsRegistrations() {
        HealthSystem health = isolated(new FakeClock());
        health.preflight().add(HealthChecks.booleanCheck("camera",
                () -> true, "ok", "no"));
        health.monitors().add(Monitors.booleanMonitor("camera-live",
                () -> true, "ok", "no"));
        health.runPreflight();
        health.updateMonitors();
        health.faults().raiseWarning("note", "hi");
        assertTrue(health.isReady());

        health.clearState();
        assertEquals(1, health.preflight().size());
        assertEquals(1, health.monitors().size());
        assertFalse(health.faults().hasActiveFaults());
        assertEquals(HealthStatus.UNKNOWN, health.overallStatus());
        assertFalse(health.isReady());
    }

    @Test
    void sharedInstanceIsStableAndResettable() {
        HealthSystem first = HealthSystem.shared();
        assertSame(first, HealthSystem.shared());
        HealthSystem.resetShared();
        HealthSystem second = HealthSystem.shared();
        assertTrue(first != second);
        HealthSystem custom = isolated(new FakeClock());
        HealthSystem.setShared(custom);
        assertSame(custom, HealthSystem.shared());
    }
}
