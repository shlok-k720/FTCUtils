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
    fun gravityExtensions() {
        val lift: Actuator = FakeCRServo().toServoEx().gravityConstant(0.12)
        lift.setPosition(0.0)
        // Continuous servo closed-loop needs a sensor; gravity is on its controller.
        val controller = lift.positionController as com.rmsftc.utils.control.PositionController
        assertEquals(0.12, controller.gravityFeedforward(0.0), 1e-12)
        val arm: Actuator = FakeCRServo().toServoEx().gravityArm(0.25) { 0.0 }
        val armController = arm.positionController as com.rmsftc.utils.control.PositionController
        assertEquals(0.25, armController.gravityFeedforward(123.0), 1e-12)
    }
}
