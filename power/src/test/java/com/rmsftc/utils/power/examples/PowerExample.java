package com.rmsftc.utils.power.examples;

import com.rmsftc.utils.power.Allocation;
import com.rmsftc.utils.power.BrownoutConfig;
import com.rmsftc.utils.power.CurrentConsumer;
import com.rmsftc.utils.power.CurrentPriority;
import com.rmsftc.utils.power.caching.BulkReadCache;
import com.rmsftc.utils.power.PowerSystem;
import com.rmsftc.utils.power.caching.WriteChannel;
import com.rmsftc.utils.power.caching.WriteKind;

/**
 * Smallest useful power wiring, in Java. Compile-checked by the
 * test build; not run as a test. In a real OpMode the voltage
 * supplier reads the hub voltage sensor, the scheduler bodies do
 * the actual hardware reads/writes, and the scaled powers go to
 * the motors.
 */
public final class PowerExample {

    // Stand-ins for hardware state.
    private double batteryVolts = 13.0;
    private double drivePower;
    private double shooterPower;
    private double intakePower;
    private double encoderTicks;
    private double servoPosition;

    private final PowerSystem power = new PowerSystem(
            null,
            BrownoutConfig.builder()
                    .warnVoltage(11.5)
                    .criticalVoltage(10.5)
                    .build(),
            18.0);

    /** Call at init: register consumers and stagger hardware IO. */
    public void init() {
        power.setVoltageSupplier(() -> batteryVolts);
        power.budget().setReserveAmps(1.0);
        power.budget().register(CurrentConsumer.of(
                "drive", CurrentPriority.CRITICAL, 12.0));
        power.budget().register(CurrentConsumer.builder("shooter")
                .priority(CurrentPriority.HIGH).minAmps(1.5).build());
        power.budget().register(CurrentConsumer.of(
                "intake", CurrentPriority.NORMAL));
        power.budget().register(CurrentConsumer.of(
                "leds", CurrentPriority.SHEDDABLE));

        power.scheduler().read("encoders", 1, () -> encoderTicks++);
        power.scheduler().read("imu", 2, () -> { /* imu.update() */ });
        power.scheduler().read("color", 5, () -> { /* color.update() */ });
        power.scheduler().write("servos", 2,
                () -> servoPosition = 0.5);
        power.scheduler().setMaxTasksPerLoop(4);
        power.profiler().setLoopBudgetMillis(20);

        power.brownout().addListener(event ->
                System.out.println(event.line()));

        // Photon-style writes: queue all loop, flush once. In a real
        // OpMode the writers are flMotor::setPower etc. and
        // LynxBulkCache.install(hardwareMap, power) sets the hubs
        // to manual bulk caching.
        power.writes().register(WriteChannel.of(
                "drive", WriteKind.MOTOR, "control", v -> drivePower = v));
        power.writes().register(WriteChannel.builder(
                        "claw", WriteKind.SERVO, "expansion",
                        v -> servoPosition = v)
                .tolerance(0.002).maxRefreshHz(50).build());
        power.writes().setParallelizeServos(false); // servo power module
        power.bulkReads().register("control", "encoder",
                () -> encoderTicks);
    }

    /** Call every loop with the powers you want to write. */
    public String loop(double wantDrive, double wantShooter,
                       double wantIntake) {
        // One bulk snapshot for the whole loop, then voltage sample
        // + brownout derate + due reads/writes + loop timing.
        power.bulkReads().refresh();
        power.loop();

        power.profiler().measure("drive-math", () -> {
            // ... follower / PID math ...
        });

        Allocation allocation = power.budget()
                .requestPower("drive", wantDrive, 9.6)
                .requestPower("shooter", wantShooter, 6.0)
                .requestPower("intake", wantIntake, 4.0)
                .request("leds", 0.5)
                .allocate();

        shooterPower = allocation.applyToPower("shooter", wantShooter);
        intakePower = allocation.applyToPower("intake", wantIntake);
        // Queue instead of writing directly; unchanged/coalesced
        // values never reach the bus.
        power.writes().queue("drive",
                allocation.applyToPower("drive", wantDrive));
        power.writes().queue("claw", 0.5);
        power.writes().flush();

        return power.summary();
    }

    public static void main(String[] args) {
        PowerExample example = new PowerExample();
        example.init();
        System.out.println(example.loop(0.8, 0.9, 0.7));
        example.batteryVolts = 10.2; // sagging hard
        for (int i = 0; i < 5; i++) {
            System.out.println(example.loop(1.0, 1.0, 1.0));
        }
    }
}
