package com.rmsftc.utils.health;

import com.rmsftc.utils.logger.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MonitorsTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    @Test
    void thresholdMonitorsClassifyAndReportValue() {
        AtomicReference<Double> voltage = new AtomicReference<>(12.6);
        MonitorRegistry monitors = new MonitorRegistry(new FakeClock())
                .add(Monitors.batteryVoltage(voltage::get));
        assertEquals(HealthStatus.UNKNOWN, monitors.overallStatus());

        MonitorReading reading = monitors.updateAll().get(0);
        assertEquals(HealthStatus.PASS, reading.getStatus());
        assertEquals(12.6, reading.getValue(), 0.001);
        assertEquals("power", reading.getCategory());
        assertTrue(reading.line().contains("12.60 V"), reading.line());

        voltage.set(11.7);
        assertEquals(HealthStatus.WARN, monitors.updateAll().get(0).getStatus());
        voltage.set(10.5);
        assertEquals(HealthStatus.FAIL, monitors.updateAll().get(0).getStatus());
        voltage.set(Double.NaN);
        MonitorReading nan = monitors.updateAll().get(0);
        assertEquals(HealthStatus.FAIL, nan.getStatus());
        assertTrue(nan.getMessage().contains("NaN"), nan.line());
        assertTrue(monitors.summary().contains("FAIL"), monitors.summary());
    }

    @Test
    void staleMonitorAgesFromNeverToFail() {
        FakeClock clock = new FakeClock();
        AtomicLong lastFrame = new AtomicLong(0);
        MonitorRegistry monitors = new MonitorRegistry(clock)
                .add(Monitors.stale("camera-frame", lastFrame::get, 0.25, 1.0));

        assertEquals(HealthStatus.UNKNOWN, monitors.updateAll().get(0).getStatus());
        lastFrame.set(clock.nanos());
        assertEquals(HealthStatus.PASS, monitors.updateAll().get(0).getStatus());
        clock.advanceSeconds(0.5);
        MonitorReading warn = monitors.updateAll().get(0);
        assertEquals(HealthStatus.WARN, warn.getStatus());
        assertEquals(0.5, warn.getValue(), 0.001);
        clock.advanceSeconds(1.0);
        assertEquals(HealthStatus.FAIL, monitors.updateAll().get(0).getStatus());
        lastFrame.set(clock.nanos());
        assertEquals(HealthStatus.PASS, monitors.updateAll().get(0).getStatus());
    }

    @Test
    void loopMonitorMeasuresTickGapsAndAverages() {
        FakeClock clock = new FakeClock();
        LoopMonitor loop = new LoopMonitor("loop", 25, 50);
        MonitorRegistry monitors = new MonitorRegistry(clock).add(loop);

        assertEquals(HealthStatus.UNKNOWN, monitors.updateAll().get(0).getStatus());
        clock.advanceMillis(10);
        MonitorReading reading = monitors.updateAll().get(0);
        assertEquals(HealthStatus.PASS, reading.getStatus());
        assertEquals(10.0, loop.getAverageMillis(), 0.001);

        // Sustained slow loops drag the average into WARN, then FAIL.
        for (int i = 0; i < 20; i++) {
            clock.advanceMillis(40);
            monitors.updateAll();
        }
        assertEquals(HealthStatus.WARN, monitors.getReading("loop").getStatus());
        for (int i = 0; i < 200; i++) {
            clock.advanceMillis(80);
            monitors.updateAll();
        }
        assertEquals(HealthStatus.FAIL, monitors.getReading("loop").getStatus());
        assertEquals(80.0, loop.getMaxMillis(), 0.001);
        assertEquals(80.0, loop.getP95Millis(), 0.001);
        assertTrue(loop.getOverrunCount() > 0);

        loop.reset();
        assertEquals(0, loop.getSampleCount());
        assertTrue(Double.isNaN(loop.getAverageMillis()));
    }

    @Test
    void loopMonitorManualRecording() {
        LoopMonitor loop = new LoopMonitor("loop", 25, 50, 4);
        loop.setMeasureOnUpdate(false);
        loop.record(0.010);
        loop.record(0.020);
        loop.recordNanos(30_000_000L);
        MonitorReading reading = loop.update(123);
        assertEquals(20.0, reading.getValue(), 0.001);
        assertEquals(HealthStatus.PASS, reading.getStatus());
        assertTrue(reading.getMessage().contains("p95"), reading.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> new LoopMonitor("loop", 50, 25));
    }

    @Test
    void stallMonitorNeedsSustainedStall() {
        FakeClock clock = new FakeClock();
        AtomicReference<Double> power = new AtomicReference<>(0.0);
        AtomicReference<Double> rpm = new AtomicReference<>(0.0);
        StallMonitor stall = StallMonitor.builder("shooter-stall")
                .power(power::get)
                .velocity(rpm::get)
                .minPower(0.3)
                .minVelocity(200)
                .warnAfterSeconds(0.5)
                .failAfterSeconds(1.5)
                .build();
        MonitorRegistry monitors = new MonitorRegistry(clock).add(stall);

        // Uncommanded and still: fine.
        assertEquals(HealthStatus.PASS, monitors.updateAll().get(0).getStatus());
        // Commanded and spinning: fine.
        power.set(0.8);
        rpm.set(3000.0);
        assertEquals(HealthStatus.PASS, monitors.updateAll().get(0).getStatus());
        // Jam: warn after 0.5 s, fail after 1.5 s.
        rpm.set(0.0);
        assertEquals(HealthStatus.PASS, monitors.updateAll().get(0).getStatus());
        clock.advanceSeconds(0.6);
        assertEquals(HealthStatus.WARN, monitors.updateAll().get(0).getStatus());
        assertTrue(stall.isStalled());
        clock.advanceSeconds(1.0);
        MonitorReading fail = monitors.updateAll().get(0);
        assertEquals(HealthStatus.FAIL, fail.getStatus());
        assertEquals(1.6, fail.getValue(), 0.001);
        // Driver lets go: timer clears immediately.
        power.set(0.0);
        assertEquals(HealthStatus.PASS, monitors.updateAll().get(0).getStatus());
        assertFalse(stall.isStalled());
    }

    @Test
    void faultWiringRaisesOncePerTransition() {
        FakeClock clock = new FakeClock();
        HealthFaultRegistry faults = new HealthFaultRegistry(clock, false);
        AtomicBoolean connected = new AtomicBoolean(true);
        MonitorRegistry monitors = new MonitorRegistry(clock)
                .add(Monitors.booleanMonitor("camera", connected::get,
                        "connected", "not connected"));
        monitors.setFaultRegistry(faults);

        monitors.updateAll();
        assertFalse(faults.hasActiveFaults());
        connected.set(false);
        monitors.updateAll();
        monitors.updateAll();
        monitors.updateAll();
        assertTrue(faults.isActive("monitor:camera"));
        assertEquals(1, faults.count("monitor:camera"));
        assertEquals(FaultSeverity.CRITICAL,
                faults.getFault("monitor:camera").getSeverity());
        connected.set(true);
        monitors.updateAll();
        assertFalse(faults.isActive("monitor:camera"));
    }

    @Test
    void warnFaultsAreOptIn() {
        FakeClock clock = new FakeClock();
        HealthFaultRegistry faults = new HealthFaultRegistry(clock, false);
        AtomicReference<Double> voltage = new AtomicReference<>(11.7);
        MonitorRegistry monitors = new MonitorRegistry(clock)
                .add(Monitors.batteryVoltage(voltage::get));
        monitors.setFaultRegistry(faults);
        monitors.updateAll();
        assertFalse(faults.hasActiveFaults());

        monitors.setRaiseFaultsOnWarn(true);
        voltage.set(12.6);
        monitors.updateAll();
        voltage.set(11.7);
        monitors.updateAll();
        assertTrue(faults.isActive("monitor:battery"));
        assertEquals(FaultSeverity.WARNING,
                faults.getFault("monitor:battery").getSeverity());
        voltage.set(12.6);
        monitors.updateAll();
        assertFalse(faults.isActive("monitor:battery"));
    }

    @Test
    void throwingMonitorFailsWithoutHidingTheRest() {
        MonitorRegistry monitors = new MonitorRegistry(new FakeClock())
                .add(Monitors.value("boom", () -> {
                    throw new IllegalStateException("bus error");
                }, value -> HealthStatus.PASS, ""))
                .add(Monitors.booleanMonitor("fine", () -> true, "ok", "no"));
        java.util.List<MonitorReading> readings = monitors.updateAll();
        assertEquals(HealthStatus.FAIL, readings.get(0).getStatus());
        assertTrue(readings.get(0).getMessage().contains("bus error"));
        assertEquals(HealthStatus.PASS, readings.get(1).getStatus());
        assertEquals(1, monitors.problems().size());
    }

    @Test
    void duplicateNamesThrowAndRemoveClearsFault() {
        FakeClock clock = new FakeClock();
        HealthFaultRegistry faults = new HealthFaultRegistry(clock, false);
        MonitorRegistry monitors = new MonitorRegistry(clock)
                .add(Monitors.booleanMonitor("camera", () -> false, "ok", "no"));
        monitors.setFaultRegistry(faults);
        assertThrows(IllegalStateException.class, () -> monitors.add(
                Monitors.booleanMonitor("camera", () -> true, "ok", "no")));
        monitors.updateAll();
        assertTrue(faults.isActive("monitor:camera"));
        assertTrue(monitors.remove("camera"));
        assertFalse(faults.isActive("monitor:camera"));
        assertThrows(IllegalArgumentException.class, () -> monitors.updateOne("camera"));
    }
}
