package com.rmsftc.utils.health.examples;

import com.rmsftc.utils.health.FaultSeverity;
import com.rmsftc.utils.health.HealthSystem;
import com.rmsftc.utils.health.PreflightReport;

/**
 * Smallest useful health wiring, in Java. Compile-checked by the
 * test build; not run as a test. In a real OpMode the suppliers read
 * the voltage sensor, the camera, and the shooter; the dashboard
 * page is {@code new HealthPage()} in the ftc module, showing this
 * same shared system. Wire it once per process — registering the
 * same check/monitor name twice throws.
 */
public final class HealthExample {

    // Stand-ins for hardware readings.
    private double batteryVolts = 12.6;
    private boolean cameraConnected = true;
    private double shooterPower;
    private double shooterRpm;

    private final HealthSystem health = HealthSystem.shared()
            .registerFault("shooter-jam", FaultSeverity.CRITICAL,
                    "shooter", "Ball stuck at the ramp")
            .batteryCheck(() -> batteryVolts)
            .booleanCheck("camera", () -> cameraConnected, "not connected")
            .optionalBooleanCheck("leds", () -> false, "not connected")
            .batteryMonitor(() -> batteryVolts)
            .loopMonitor()
            .stallMonitor("shooter-stall",
                    () -> shooterPower, () -> shooterRpm, 200);

    /** Call at OpMode init; show problems before the match starts. */
    public boolean init() {
        PreflightReport report = health.runPreflight();
        report.problemLines().forEach(System.out::println);
        return report.isReady();
    }

    /** Call every loop; monitors raise/clear faults on transitions. */
    public void loop() {
        System.out.println(health.tick());
    }

    public static void main(String[] args) {
        HealthExample example = new HealthExample();
        example.init();
        example.loop();
        example.batteryVolts = 10.8;
        example.cameraConnected = false;
        example.init();
        example.loop();
        example.health.lines().forEach(System.out::println);
    }
}
