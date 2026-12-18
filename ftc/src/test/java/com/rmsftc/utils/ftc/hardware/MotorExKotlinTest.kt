package com.rmsftc.utils.ftc.hardware

import com.rmsftc.utils.control.LimiterConfig
import com.rmsftc.utils.test.hardware.FakeDcMotorEx
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Kotlin example: the [toMotorEx] extension, as robot Kotlin code would use it. */
class MotorExKotlinTest {
    @Test
    fun toMotorExExtension() {
        val fake = FakeDcMotorEx()
        val motor = fake.toMotorEx(LimiterConfig { it.maxRate.set(2.0) })
        motor.setPower(1.0)
        assertTrue(motor.update(0.1))
        assertEquals(0.2, motor.appliedPower, 1e-12)
        assertEquals(1, fake.powerWriteCount)

        val plain = FakeDcMotorEx().toMotorEx()
        plain.setPower(0.5)
        assertTrue(plain.update(0.02))
        assertFalse(plain.update(0.02))
        plain.stopNow()
        assertEquals(0.0, plain.appliedPower, 0.0)
    }
}
