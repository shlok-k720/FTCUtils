package com.rmsftc.utils.health

import com.rmsftc.utils.logger.Logger
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Kotlin ease surface: configure/shared DSL, builder defaults, tick. */
class HealthEaseKotlinTest {

    @AfterEach
    fun tearDown() {
        Logger.reset()
        HealthSystem.resetShared()
    }

    @Test
    fun sharedHealthSystemConfiguresTheSharedInstance() {
        var voltage = 12.6
        val health = sharedHealthSystem {
            fault("shooter-jam", FaultSeverity.CRITICAL, "shooter", "Ball stuck")
            preflight {
                batteryVoltage { voltage }
                optionalBooleanCheck("leds", failMessage = "dark") { false }
                notNull("camera") { Any() }
                valueEquals("alliance", "RED") { "RED" }
            }
            monitors {
                batteryVoltage { voltage }
                loopTime()
                currentDraw { 10.0 }
                booleanWarnMonitor("camera-live", warnMessage = "dropped") { true }
                range("arm", min = 0.0, max = 10.0) { 5.0 }
                stale("frame") { 1_000_000_000L }
                age("vision") { 0.1 }
            }
        }
        assertSame(HealthSystem.shared(), health)
        assertEquals(4, health.preflight().size())
        assertEquals(7, health.monitors().size())

        val report = health.runPreflight()
        assertTrue(report.isReady, report.summary()) // LEDs only warn
        assertEquals(2, report.problemLines().size) // summary + LEDs
        assertTrue(health.tick(1_000_000_000L).contains("ready"), health.summary())
    }

    @Test
    fun configureAddsToAnExistingSystem() {
        val health = HealthSystem(null, false)
        val returned = health.configure {
            preflight { booleanCheck("camera") { true } }
            monitors { loopTime(warnMillis = 10.0) }
        }
        assertSame(health, returned)
        assertTrue(health.runPreflight().isReady)
        assertEquals(
            LoopMonitor.DEFAULT_FAIL_MILLIS,
            (health.monitors().getMonitor("loop") as LoopMonitor).failMillis,
        )
    }

    @Test
    fun builderDefaultsStillFailWhenTheyShould() {
        var alliance: String? = null
        val health = healthSystem(mirrorFaultsToLogger = false) {
            preflight {
                notNull("camera") { null }
                valueEquals("alliance", "RED") { alliance }
            }
            monitors {
                currentDraw { 19.0 } // past the 18 A default fail
                age("vision") { 2.0 } // past the 1 s default fail
            }
        }
        val report = health.runPreflight()
        assertFalse(report.isReady, report.summary())
        assertTrue(report.problemLines().toString().contains("missing"))
        health.updateMonitors(1_000_000_000L)
        assertEquals(HealthStatus.FAIL, health.monitors().overallStatus())
    }
}
