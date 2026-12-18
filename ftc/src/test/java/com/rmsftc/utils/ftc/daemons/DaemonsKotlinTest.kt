package com.rmsftc.utils.ftc.daemons

import com.rmsftc.utils.test.FakeClock
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

/** Kotlin example: registerDaemon lambda + Clock.instance, as robot Kotlin code would use it. */
class DaemonsKotlinTest {
    @BeforeEach
    fun setUp() {
        Daemons.resetForTest()
        Clock.resetInstance()
    }

    @AfterEach
    fun tearDown() {
        Daemons.resetForTest()
        Clock.resetInstance()
    }

    @Test
    fun kotlinLambdaAndClockInstance() {
        val fake = FakeClock()
        Clock.instance = Clock(fake)
        assertSame(fake, Clock.instance.source)

        val ticks = AtomicInteger()
        registerDaemon("counter") { ticks.incrementAndGet() }
        fake.add(1_000_000_000L)
        Daemons.tickOnce(0.005)
        assertEquals(1, ticks.get())
        assertEquals(1.0, Clock.instance.nowSeconds(), 1e-12)
        // dt is the daemon tick interval, documented as such.
        fake.add(5_000_000L)
        Daemons.tickOnce(0.005)
        assertEquals(0.005, Clock.instance.dtSeconds(), 1e-12)
    }
}
