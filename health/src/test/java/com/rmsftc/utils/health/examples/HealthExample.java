package com.rmsftc.utils.health.examples;

import com.rmsftc.utils.health.CheckResult;
import com.rmsftc.utils.health.FaultDefinition;
import com.rmsftc.utils.health.FaultSeverity;
import com.rmsftc.utils.health.HealthChecks;
import com.rmsftc.utils.health.HealthSystem;
import com.rmsftc.utils.health.LoopMonitor;
import com.rmsftc.utils.health.Monitors;
import com.rmsftc.utils.health.PreflightReport;
import com.rmsftc.utils.health.StallMonitor;

/**
 * Smallest useful health wiring, in Java. Compile-checked by the
 * test build; not run as a test. In a real OpMode the suppliers read
 * the voltage sensor, the camera, and the shooter; the dashboard
 * page is {@code new HealthPage()} in the ftc module, showing this
 * same shared system.
 */
public final class HealthExample {

    // Stand-ins for hardware readings.
    private double batteryVolts = 12.6;
    private boolean cameraConnected = true;
    private double shooterPower;
    private double shooterRpm;

    private final HealthSystem health = HealthSystem.shared();

    public HealthExample() {
        health.faults().register(FaultDefinition.of("shooter-jam",
                FaultSeverity.CRITICAL, "shooter", "Ball stuck at the ramp"));
        health.preflight()
                .add(HealthChecks.batteryVoltage(() -> batteryVolts))
                .add(HealthChecks.booleanCheck("camera",
                        () -> cameraConnected, "connected", "not connected"))
                .add(HealthChecks.optional(HealthChecks.booleanCheck("leds",
                        () -> false, "connected", "not connected")));
        health.monitors()
                .add(Monitors.batteryVoltage(() -> batteryVolts))
                .add(new LoopMonitor("loop", 25, 50))
                .add(StallMonitor.builder("shooter-stall")
                        .power(() -> shooterPower)
                        .velocity(() -> shooterRpm)
                        .minVelocity(200)
                        .build());
    }

    /** Call at OpMode init; show problems before the match starts. */
    public boolean init() {
        PreflightReport report = health.runPreflight();
        System.out.println(report.summary());
        for (CheckResult problem : report.problems()) {
            System.out.println("  " + problem.line());
        }
        return report.isReady();
    }

    /** Call every loop; monitors raise/clear faults on transitions. */
    public void loop() {
        health.updateMonitors();
        System.out.println(health.summary());
    }

    public static void main(String[] args) {
        HealthExample example = new HealthExample();
        example.init();
        example.loop();
        example.batteryVolts = 10.8;
        example.cameraConnected = false;
        example.init();
        example.loop();
        for (String line : example.health.lines()) {
            System.out.println(line);
        }
    }
}
