package com.rmsftc.utils.power

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class PowerKotlinTest {

    @Test
    fun dslBuildsWiredSystem() {
        var voltage = 13.0
        val reads = AtomicInteger()
        val writes = AtomicInteger()
        val power = powerSystem {
            voltage { voltage }
            brownout {
                warnVoltage = 11.5
                criticalVoltage = 10.5
                confirmSamples = 1
                recoverySamples = 1
                smoothingAlpha = 1.0
            }
            budget(amps = 20.0, reserveAmps = 2.0) {
                consumer("drive", CurrentPriority.CRITICAL, maxAmps = 12.0)
                consumer("shooter", CurrentPriority.HIGH, minAmps = 1.5)
                consumer("intake")
            }
            scheduler(maxTasksPerLoop = 4) {
                read("bulk-read", every = 1) { reads.incrementAndGet() }
                write("servos", every = 2) { writes.incrementAndGet() }
            }
            profiler(loopBudgetMillis = 20.0)
        }

        power.loop()
        power.loop()
        assertEquals(2, reads.get())
        assertEquals(1, writes.get())
        assertEquals(18.0, power.budget().effectiveBudgetAmps(), 1e-9)

        voltage = 11.0 // WARNING -> derate 0.75
        power.loop()
        assertEquals(BrownoutState.WARNING, power.brownout().state)
        assertEquals(0.75, power.budget().derateFactor, 1e-9)

        val allocation = power.budget()
            .request("drive", 12.0)
            .request("shooter", 6.0)
            .request("intake", 6.0)
            .allocate()
        assertTrue(allocation.isOverBudget)
        assertEquals(12.0, allocation.grantedFor("drive"), 1e-9)
    }

    @Test
    fun extensionsWork() {
        val clock = FakeClock()
        val profiler = LoopProfiler(clock)
        val value = profiler.measured("vision") {
            clock.advanceMillis(3.0)
            42
        }
        assertEquals(42, value)
        assertEquals(3.0, profiler.getSection("vision").meanMillis, 1e-9)

        val scheduler = HardwareScheduler(clock)
        val runs = AtomicInteger()
        scheduler.readTask("imu", every = 2) { runs.incrementAndGet() }
        scheduler.writeTask("led", every = 1) { }
        scheduler.runDue()
        scheduler.runDue()
        assertEquals(1, runs.get())

        val budget = CurrentBudget(10.0, clock)
            .consumer("drive", CurrentPriority.CRITICAL, maxAmps = 8.0)
        assertTrue(budget.isRegistered("drive"))

        val detector = BrownoutDetector(
            brownoutConfig {
                confirmSamples = 1
                smoothingAlpha = 1.0
            },
            clock,
            null,
        )
        val events = mutableListOf<BrownoutEvent>()
        detector.onTransition { events.add(it) }
        detector.update(10.0)
        assertEquals(1, events.size)
        assertEquals(BrownoutState.CRITICAL, events[0].toState)
    }
}

class PhotonStyleKotlinTest {
    @org.junit.jupiter.api.Test
    fun writesAndBulkReadsDsl() {
        val written = mutableListOf<Double>()
        var encoder = 42
        val power = powerSystem {
            writes {
                motor("fl", hub = "control") { written += it }
                servo("claw", hub = "expansion", tolerance = 0.002,
                    maxRefreshHz = 50.0) { written += it }
                parallelize(motors = true, servos = false)
            }
            bulkReads {
                registerHub("control") { }
                read("control", "flTicks") { encoder }
            }
        }
        power.bulkReads().refresh()
        org.junit.jupiter.api.Assertions.assertEquals(
            42, power.bulkReads().get<Int>("flTicks").get())
        power.writes().set("fl", 0.5)
        power.writes().set("claw", 0.25)
        power.writes().flush()
        org.junit.jupiter.api.Assertions.assertEquals(
            listOf(0.5, 0.25), written)
        org.junit.jupiter.api.Assertions.assertFalse(
            power.writes().isParallelizeServos)
    }
}
