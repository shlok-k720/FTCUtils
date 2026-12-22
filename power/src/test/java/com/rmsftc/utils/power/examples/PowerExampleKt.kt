package com.rmsftc.utils.power.examples

import com.rmsftc.utils.power.measured
import com.rmsftc.utils.power.powerSystem

/**
 * Smallest useful power wiring, in Kotlin. Compile-checked by the
 * test build; not run as a test. In a real OpMode the voltage
 * supplier reads the hub voltage sensor, the scheduler bodies do
 * the actual hardware reads/writes, and the scaled powers go to
 * the motors. Defaults not spelled out: 18 A budget, warn 11.5 V /
 * critical 10.5 V (shown once below as the tuning point).
 */
class PowerExampleKt {

    // Stand-ins for hardware state.
    var batteryVolts = 13.0
    var drivePower = 0.0
    var shooterPower = 0.0
    var intakePower = 0.0
    private var encoderTicks = 0.0
    private var servoPosition = 0.0

    // Flat DSL: tuning as properties, registrations at top level.
    // Photon-style writes queue all loop and flush once (runLoop
    // does it); in a real OpMode LynxBulkCache.install(hardwareMap,
    // power) sets the hubs to manual bulk caching.
    private val power = powerSystem {
        voltage { batteryVolts }
        brownout(11.5, 10.5)
        reserveAmps = 1.0
        loopBudgetMillis = 20.0
        maxTasksPerLoop = 4
        critical("drive", maxAmps = 12.0)
        high("shooter", minAmps = 1.5)
        consumer("intake")
        sheddable("leds")
        read("encoders") { encoderTicks++ }
        read("imu", every = 2) { /* imu.update() */ }
        read("color", every = 5) { /* color.update() */ }
        write("servos", every = 2) { servoPosition = 0.5 }
        onBrownout { println(it.line()) }
        motor("drive", hub = "control") { drivePower = it }
        servo("claw", hub = "expansion", tolerance = 0.002,
            maxRefreshHz = 50.0) { servoPosition = it }
        parallelize(servos = false) // servo power module
        bulkRead("control", "encoder") { encoderTicks }
    }

    /** Call every loop with the powers you want to write. */
    fun loop(wantDrive: Double, wantShooter: Double, wantIntake: Double): String {
        // Bulk snapshot + voltage/brownout derate + due reads/writes
        // + loop timing, then the body, then queued writes flush.
        power.runLoop {
            power.measured("drive-math") {
                // ... follower / PID math ...
            }
            power.requestPower("drive", wantDrive, 9.6)
                .requestPower("shooter", wantShooter, 6.0)
                .requestPower("intake", wantIntake, 4.0)
                .request("leds", 0.5)
                .allocate()
            shooterPower = power.applyToPower("shooter", wantShooter)
            intakePower = power.applyToPower("intake", wantIntake)
            // Queue instead of writing directly; unchanged/coalesced
            // values never reach the bus.
            power.queueScaled("drive", wantDrive).queue("claw", 0.5)
        }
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
