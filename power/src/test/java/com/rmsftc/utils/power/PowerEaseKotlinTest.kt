package com.rmsftc.utils.power

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

/** The flat Kotlin DSL, operators, and nested-block compatibility. */
class PowerEaseKotlinTest {

    @Test
    fun flatDslWiresEverything() {
        var voltage = 13.0
        val reads = AtomicInteger()
        val written = mutableListOf<Double>()
        val events = mutableListOf<BrownoutEvent>()
        val power = powerSystem {
            voltage { voltage }
            brownout(11.5, 10.5)
            budgetAmps = 20.0
            reserveAmps = 2.0
            loopBudgetMillis = 20.0
            maxTasksPerLoop = 4
            critical("drive", maxAmps = 12.0)
            high("shooter", minAmps = 1.5)
            consumer("intake")
            sheddable("leds")
            read("encoders") { reads.incrementAndGet() }
            write("servos", every = 2) { }
            onBrownout { events.add(it) }
            motor("drive", hub = "control") { written += it }
            servo("claw", hub = "expansion", tolerance = 0.002,
                maxRefreshHz = 50.0) { written += it }
            parallelize(servos = false)
            bulkRead("control", "ticks") { 42 }
        }

        assertEquals(18.0, power.budget().effectiveBudgetAmps(), 1e-9)
        assertEquals(4, power.scheduler().maxTasksPerLoop)
        assertEquals(20.0, power.profiler().loopBudgetMillis, 1e-9)
        assertFalse(power.writes().isParallelizeServos)

        power.runLoop {
            val value = power.measured("math") { 42 }
            assertEquals(42, value)
            power.request("drive", 12.0)
                .request("shooter", 6.0)
                .request("intake", 6.0)
                .allocate()
            power.queueScaled("drive", 0.5)
            power["claw"] = 0.25
        }
        assertEquals(1, reads.get())
        assertEquals(42, power.bulkReads().get<Int>("ticks").get())
        assertEquals(listOf(0.5, 0.25), written)
        assertEquals(1.0, power.scaleFor("drive"), 1e-9)
    }

    @Test
    fun nestedBlocksStillWorkAndMixWithFlat() {
        val reads = AtomicInteger()
        val written = mutableListOf<Double>()
        val power = powerSystem {
            voltage { 13.0 }
            budget(amps = 20.0, reserveAmps = 2.0) {
                critical("drive", maxAmps = 12.0)
                high("shooter", minAmps = 1.5)
                consumer("intake")
                sheddable("leds")
            }
            scheduler(maxTasksPerLoop = 4) {
                read("bulk-read") { reads.incrementAndGet() }
                write("servos", every = 2) { }
            }
            profiler(loopBudgetMillis = 20.0)
            writes {
                motor("fl", hub = "control") { written += it }
                parallelize(motors = true, servos = false)
            }
            bulkReads {
                registerHub("control") { }
                read("control", "flTicks") { 42 }
            }
            // Flat registration after nested blocks still applies.
            low("extra")
        }

        power.refreshAndLoop()
        assertEquals(1, reads.get())
        assertEquals(42, power.bulkReads().get<Int>("flTicks").get())
        assertTrue(power.budget().isRegistered("extra"))
        assertEquals(18.0, power.budget().effectiveBudgetAmps(), 1e-9)
        power.writes()["fl"] = 0.5
        power.endLoop()
        assertEquals(listOf(0.5), written)
    }

    @Test
    fun defaultsAndOperators() {
        val plain = powerSystem()
        assertEquals(
            CurrentBudget.DEFAULT_BUDGET_AMPS,
            plain.budget().budgetAmps, 1e-9,
        )

        var voltage = 13.0
        val power = powerSystem({ voltage }) {
            critical("drive", maxAmps = 12.0)
            consumer("intake")
        }
        power.loop()
        assertEquals(13.0, power.batteryVoltage(), 1e-9)

        val budget = power.budget()
        budget["drive"] = 24.0
        budget["intake"] = 6.0
        val allocation = budget.allocate()
        assertEquals(12.0, allocation.grantedFor("drive"), 1e-9)
        assertEquals(0.5, allocation["drive"], 1e-9)

        val standalone = CurrentBudget(10.0)
            .critical("drive", maxAmps = 8.0)
            .high("shooter")
            .sheddable("leds")
        assertTrue(standalone.isRegistered("leds"))

        val config = brownoutConfig(11.8, 10.8)
        assertEquals(11.8, config.warnVoltage, 1e-9)
        assertEquals(10.8, config.criticalVoltage, 1e-9)
    }
}
