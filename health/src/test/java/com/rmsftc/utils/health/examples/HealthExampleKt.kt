package com.rmsftc.utils.health.examples

import com.rmsftc.utils.health.CheckResult
import com.rmsftc.utils.health.FaultSeverity
import com.rmsftc.utils.health.HealthSystem
import com.rmsftc.utils.health.healthSystem
import com.rmsftc.utils.health.ready

/**
 * Smallest useful health wiring, in Kotlin. Compile-checked by the
 * test build; not run as a test. In a real OpMode the suppliers read
 * the voltage sensor, the camera, and the shooter; the dashboard
 * page is `HealthPage()` in the ftc module, showing the shared
 * system.
 */
class HealthExampleKt {
    // Stand-ins for hardware readings.
    var batteryVolts = 12.6
    var cameraConnected = true
    var shooterPower = 0.0
    var shooterRpm = 0.0

    val health: HealthSystem = healthSystem {
        fault("shooter-jam", FaultSeverity.CRITICAL, "shooter", "Ball stuck at the ramp")
        preflight {
            batteryVoltage { batteryVolts }
            booleanCheck("camera", failMessage = "not connected") { cameraConnected }
            optionalCheck("leds") { CheckResult.fail("leds", "not connected") }
        }
        monitors {
            batteryVoltage { batteryVolts }
            loopTime(warnMillis = 25.0, failMillis = 50.0)
            stall(
                "shooter-stall",
                minVelocity = 200.0,
                power = { shooterPower },
                velocity = { shooterRpm },
            )
        }
    }

    /** Call at OpMode init; show problems before the match starts. */
    fun init(): Boolean {
        val report = health.runPreflight()
        println(report.summary())
        report.problems().forEach { println("  ${it.line()}") }
        return report.isReady
    }

    /** Call every loop; monitors raise/clear faults on transitions. */
    fun loop() {
        health.updateMonitors()
        println(health.summary())
        check(health.ready || health.faults().hasActiveFaults())
    }
}

fun main() {
    val example = HealthExampleKt()
    example.init()
    example.loop()
    example.batteryVolts = 10.8
    example.cameraConnected = false
    example.init()
    example.loop()
    example.health.lines().forEach(::println)
}
