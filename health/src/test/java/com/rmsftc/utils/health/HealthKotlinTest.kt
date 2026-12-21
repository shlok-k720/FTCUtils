package com.rmsftc.utils.health

import com.rmsftc.utils.logger.Logger
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HealthKotlinTest {

    @AfterEach
    fun tearDown() {
        Logger.reset()
        HealthSystem.resetShared()
    }

    @Test
    fun dslBuildsAWorkingSystem() {
        var voltage = 12.6
        var cameraConnected = true
        val health = healthSystem(mirrorFaultsToLogger = false) {
            fault("shooter-jam", FaultSeverity.CRITICAL, "shooter", "Ball stuck at the ramp")
            preflight {
                batteryVoltage { voltage }
                booleanCheck("camera", failMessage = "not connected") { cameraConnected }
                check("alliance") { CheckResult.pass("alliance", "RED") }
                optionalCheck("leds") { CheckResult.fail("leds", "not connected") }
            }
            monitors {
                batteryVoltage { voltage }
                loopTime(warnMillis = 25.0, failMillis = 50.0)
                booleanMonitor("camera-live", failMessage = "dropped") { cameraConnected }
            }
        }

        val report = health.runPreflight()
        assertTrue(report.isReady, report.summary())
        assertEquals(HealthStatus.WARN, report.overallStatus) // optional LEDs
        health.updateMonitors()
        assertTrue(health.ready, health.summary())

        health.faults().raise("shooter-jam", "velocity 0")
        assertFalse(health.ready)
        assertEquals(HealthStatus.FAIL, health.status)
        // Worst first; the optional LEDs failure raised its warning fault.
        assertEquals(
            listOf("shooter-jam", "preflight:leds"),
            health.faults().active.map { it.code },
        )
        health.faults().clear("shooter-jam")

        voltage = 10.8
        cameraConnected = false
        assertFalse(health.runPreflight().isReady)
        health.updateMonitors()
        assertEquals(HealthStatus.FAIL, health.status)
    }

    @Test
    fun preflightExtensionsRegisterLambdaChecks() {
        val preflight = Preflight()
            .booleanCheck("camera", failMessage = "not connected") { true }
            .check("battery") { CheckResult.warn("battery", "11.8 V") }
        val report = preflight.runAll()
        assertTrue(report.isReady, report.summary())
        assertEquals(2, report.results.size)
    }

    @Test
    fun stallDslWiresSuppliers() {
        var power = 0.0
        val health = healthSystem(mirrorFaultsToLogger = false) {
            monitors {
                stall(
                    "intake-stall",
                    minVelocity = 100.0,
                    power = { power },
                    velocity = { 0.0 },
                )
            }
        }
        health.updateMonitors(1_000_000_000L)
        assertEquals(HealthStatus.PASS, health.monitors().overallStatus())
        power = 0.9
        health.updateMonitors(1_000_000_000L)
        health.updateMonitors(3_000_000_000L)
        assertEquals(HealthStatus.FAIL, health.monitors().overallStatus())
        assertTrue(health.faults().isActive("monitor:intake-stall"))
    }
}
