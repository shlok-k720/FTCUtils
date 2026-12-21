package com.rmsftc.utils.power.examples

import com.rmsftc.utils.power.CurrentPriority
import com.rmsftc.utils.power.measured
import com.rmsftc.utils.power.powerSystem

/**
 * Smallest useful power wiring, in Kotlin. Compile-checked by the
 * test build; not run as a test. In a real OpMode the voltage
 * supplier reads the hub voltage sensor, the scheduler bodies do
 * the actual hardware reads/writes, and the scaled powers go to
 * the motors.
 */
class PowerExampleKt {

    // Stand-ins for hardware state.
    var batteryVolts = 13.0
    var drivePower = 0.0
    var shooterPower = 0.0
    var intakePower = 0.0
    private var encoderTicks = 0.0

    private val power = powerSystem {
        voltage { batteryVolts }
        brownout {
            warnVoltage = 11.5
            criticalVoltage = 10.5
        }
        budget(amps = 18.0, reserveAmps = 1.0) {
            consumer("drive", CurrentPriority.CRITICAL, maxAmps = 12.0)
            consumer("shooter", CurrentPriority.HIGH, minAmps = 1.5)
            consumer("intake")
            consumer("leds", CurrentPriority.SHEDDABLE)
        }
        scheduler(maxTasksPerLoop = 4) {
            read("encoders", every = 1) { encoderTicks++ }
            read("imu", every = 2) { /* imu.update() */ }
            read("color", every = 5) { /* color.update() */ }
            write("servos", every = 2) { /* servos.write() */ }
        }
        profiler(loopBudgetMillis = 20.0)
    }

    /** Call every loop with the powers you want to write. */
    fun loop(wantDrive: Double, wantShooter: Double, wantIntake: Double): String {
        power.loop()

        power.profiler().measured("drive-math") {
            // ... follower / PID math ...
        }

        val allocation = power.budget()
            .requestPower("drive", wantDrive, 9.6)
            .requestPower("shooter", wantShooter, 6.0)
            .requestPower("intake", wantIntake, 4.0)
            .request("leds", 0.5)
            .allocate()

        drivePower = allocation.applyToPower("drive", wantDrive)
        shooterPower = allocation.applyToPower("shooter", wantShooter)
        intakePower = allocation.applyToPower("intake", wantIntake)
        // driveMotor.power = drivePower; etc.

        return power.summary()
    }
}

fun main() {
    val example = PowerExampleKt()
    println(example.loop(0.8, 0.9, 0.7))
    example.batteryVolts = 10.2 // sagging hard
    repeat(5) {
        println(example.loop(1.0, 1.0, 1.0))
    }
}
