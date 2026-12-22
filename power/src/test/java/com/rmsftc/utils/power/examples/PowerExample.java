package com.rmsftc.utils.power.examples;

import com.rmsftc.utils.power.CurrentPriority;
import com.rmsftc.utils.power.PowerSystem;

/**
 * Smallest useful power wiring, in Java. Compile-checked by the
 * test build; not run as a test. In a real OpMode the voltage
 * supplier reads the hub voltage sensor, the scheduler bodies do
 * the actual hardware reads/writes, and the scaled powers go to
 * the motors. Defaults not spelled out: 18 A budget, warn 11.5 V /
 * critical 10.5 V (shown once below as the tuning point).
 */
public final class PowerExample {

    // Stand-ins for hardware state.
    private double batteryVolts = 13.0;
    private double drivePower;
    private double shooterPower;
    private double intakePower;
    private double encoderTicks;
    private double servoPosition;

    // All wiring in one chain. Photon-style writes: queue all loop,
    // flush once (runLoop does it). In a real OpMode the writers
    // are flMotor::setPower etc. and
    // LynxBulkCache.install(hardwareMap, power) sets the hubs to
    // manual bulk caching.
    private final PowerSystem power = PowerSystem.builder()
            .voltageSupplier(() -> batteryVolts)
            .brownout(11.5, 10.5)
            .reserveAmps(1.0)
            .consumer("drive", CurrentPriority.CRITICAL, 12.0)
            .consumerWithFloor("shooter", CurrentPriority.HIGH, 1.5)
            .consumer("intake", CurrentPriority.NORMAL)
            .consumer("leds", CurrentPriority.SHEDDABLE)
            .read("encoders", () -> encoderTicks++)
            .read("imu", 2, () -> { /* imu.update() */ })
            .read("color", 5, () -> { /* color.update() */ })
            .write("servos", 2, () -> servoPosition = 0.5)
            .maxTasksPerLoop(4)
            .loopBudgetMillis(20)
            .onBrownout(event -> System.out.println(event.line()))
            .motor("drive", "control", v -> drivePower = v)
            .servo("claw", "expansion", 0.002, 50,
                    v -> servoPosition = v)
            .parallelize(true, false) // servo power module
            .bulkRead("control", "encoder", () -> encoderTicks)
            .build();

    /** Call every loop with the powers you want to write. */
    public String loop(double wantDrive, double wantShooter,
                       double wantIntake) {
        // Bulk snapshot + voltage/brownout derate + due reads/writes
        // + loop timing, then the body, then queued writes flush.
        power.runLoop(() -> {
            power.measure("drive-math", () -> {
                // ... follower / PID math ...
            });
            power.requestPower("drive", wantDrive, 9.6)
                    .requestPower("shooter", wantShooter, 6.0)
                    .requestPower("intake", wantIntake, 4.0)
                    .request("leds", 0.5)
                    .allocate();
            shooterPower = power.applyToPower("shooter", wantShooter);
            intakePower = power.applyToPower("intake", wantIntake);
            // Queue instead of writing directly; unchanged/coalesced
            // values never reach the bus.
            power.queueScaled("drive", wantDrive).queue("claw", 0.5);
        });
        return power.summary();
    }

    public static void main(String[] args) {
        PowerExample example = new PowerExample();
        System.out.println(example.loop(0.8, 0.9, 0.7));
        example.batteryVolts = 10.2; // sagging hard
        for (int i = 0; i < 5; i++) {
            System.out.println(example.loop(1.0, 1.0, 1.0));
        }
    }
}
