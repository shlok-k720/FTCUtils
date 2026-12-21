package com.rmsftc.utils.ftc.hardware

import com.rmsftc.utils.test.hardware.FakeCRServo
import com.rmsftc.utils.test.hardware.FakeServo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ServoExKotlinTest {
    @Test
    fun standardServoExtension() {
        val fake = FakeServo()
        val claw: Actuator = fake.toServoEx()
        claw.setPosition(0.75)
        claw.update(0.02)
        assertEquals(0.75, fake.position, 1e-9)
        assertTrue(claw.atTarget(0.001))
    }

    @Test
    fun continuousServoExtension() {
        val fake = FakeCRServo()
        val intake = fake.toServoEx()
        intake.setPower(-0.4)
        intake.update(0.02)
        assertEquals(-0.4, fake.power, 1e-9)
        assertEquals("CONTINUOUS", intake.modeName)
    }

    @Test
    fun gravityOnOwnedControllers() {
        val lift: Actuator = FakeCRServo().toServoEx()
        lift.positionController.setGravityConstant(0.12)
        assertEquals(0.12, lift.positionController.gravityFeedforward(0.0), 1e-12)
        val arm: Actuator = FakeCRServo().toServoEx()
        arm.positionController.setGravityArm(0.25) { 0.0 }
        assertEquals(0.25, arm.positionController.gravityFeedforward(123.0), 1e-12)
        arm.velocityController.setGravityConstant(0.1)
        assertEquals(0.1, arm.velocityController.gravityFeedforward(), 1e-12)
        arm.setDirection(Direction.REVERSE)
        assertEquals(Direction.REVERSE, arm.direction)
    }
}
