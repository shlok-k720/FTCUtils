package com.rmsftc.utils.ftc.hardware

import com.rmsftc.utils.control.LimiterConfig
import com.rmsftc.utils.test.hardware.FakeDcMotorEx
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import com.rmsftc.utils.control.MotorConfig
import com.rmsftc.utils.math.units.basic.PositionUnit
import com.rmsftc.utils.math.units.basic.VelocityUnit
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

    @Test
    fun typedUnitsAndClampedTarget() {
        val config = MotorConfig { it.ticksPerRev.set(560.0) }
        val motor = FakeDcMotorEx().toMotorEx(config)
        motor.setPositionLimits(-100.0, 100.0)
        motor.setPosition(PositionUnit.REVOLUTION.of(2.0))
        assertEquals(100.0, motor.targetPosition, 0.0)
        motor.setVelocity(VelocityUnit.RPM.of(300.0))
        assertEquals(2800.0, motor.targetVelocity, 1e-9)
        assertEquals(
            300.0,
            motor.targetVelocityValue.convertTo(VelocityUnit.RPM).value, 1e-9,
        )
    }
}
