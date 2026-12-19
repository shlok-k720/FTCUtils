package com.rmsftc.utils.ftc.hardware

import com.rmsftc.utils.control.LimiterConfig
import com.rmsftc.utils.control.MotorConfig
import com.rmsftc.utils.control.VelocityController
import com.rmsftc.utils.test.hardware.FakeDcMotorEx
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Kotlin example: velocity control and a custom mode, as robot Kotlin code would use them. */
class MotorExVelocityKotlinTest {
    @Test
    fun velocityControlExample() {
        val fake = FakeDcMotorEx()
        val shooter = fake.toMotorEx(
            LimiterConfig(),
            MotorConfig { it.ticksPerRev.set(560.0) },
            VelocityController {
                it.p.set(0.001)
                it.kS.set(0.05)
                it.kV.set(1.0 / 2800.0)
            },
        )
        shooter.setVelocityRpm(150.0) // 1400 ticks/sec
        assertTrue(shooter.isVelocityMode)
        assertEquals("VELOCITY", shooter.modeName)
        assertEquals(1400.0, shooter.targetVelocity, 1e-9)

        repeat(250) {
            shooter.update(0.02)
            fake.advance(0.02)
        }
        assertEquals(1400.0, shooter.velocity, 60.0)
        assertEquals(150.0, shooter.velocityRpm, 7.0)
        assertTrue(shooter.position > 1000)

        // setPower leaves velocity mode.
        shooter.setPower(0.0)
        assertTrue(shooter.isPowerMode)
    }

    @Test
    fun customModeExample() {
        val motor = FakeDcMotorEx().toMotorEx(
            VelocityController { it.kV.set(1.0 / 2800.0) },
        )
        motor.registerMode("CONSTANT_TEST", MotorModes.of("CONSTANT_TEST") { _, _ -> 0.3 })
        motor.setMode("CONSTANT_TEST")
        assertEquals("CONSTANT_TEST", motor.modeName)
        assertTrue(motor.update(0.02))
        assertEquals(0.3, motor.appliedPower, 0.0)

        motor.setVelocity(1400.0)
        assertTrue(motor.isVelocityMode)
        assertTrue(motor.update(0.02))
        assertEquals(0.5, motor.appliedPower, 1e-12)
    }
}
