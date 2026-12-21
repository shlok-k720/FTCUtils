package com.rmsftc.utils.ftc.hardware

import com.rmsftc.utils.test.hardware.FakeCRServo
import com.rmsftc.utils.test.hardware.FakeServo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import com.rmsftc.utils.math.units.basic.PositionUnit
import com.rmsftc.utils.math.units.basic.VelocityUnit
import org.junit.jupiter.api.Assertions.assertThrows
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
    fun gravityOnPositionController() {
        val lift: Actuator = FakeCRServo().toServoEx()
        lift.positionController.setGravityConstant(0.12)
        assertEquals(0.12, lift.positionController.gravityFeedforward(0.0), 1e-12)
        val arm: Actuator = FakeCRServo().toServoEx()
        arm.positionController.setGravityArm(0.25) { 0.0 }
        assertEquals(0.25, arm.positionController.gravityFeedforward(123.0), 1e-12)
        arm.setDirection(Direction.REVERSE)
        assertEquals(Direction.REVERSE, arm.direction)
    }

    @Test
    fun typedUnitsStopAndVelocityThrows() {
        val fake = FakeServo()
        val claw = fake.toServoEx()
        claw.setAngleRange(-90.0, 90.0)
        claw.setPosition(PositionUnit.DEGREE.of(45.0))
        claw.update(0.02)
        assertEquals(0.75, fake.position, 1e-9)
        assertEquals(45.0, claw.positionValue.convertTo(PositionUnit.DEGREE).value, 1e-9)
        assertThrows(UnsupportedOperationException::class.java) { claw.setVelocity(0.5) }
        assertThrows(UnsupportedOperationException::class.java) {
            claw.setVelocity(VelocityUnit.RPM.of(60.0))
        }
        claw.stopNow()
        assertEquals("STANDARD", claw.modeName)
        assertEquals(0.75, fake.position, 1e-9)
        assertEquals(0.75, claw.targetPosition, 1e-9)
    }

    @Test
    fun continuousSensorUnits() {
        val fake = FakeCRServo()
        val intake = fake.toServoEx()
        var encoder = 0.0
        intake.setPositionSensor({ encoder }, PositionUnit.ticks(560.0))
        intake.positionController.p.set(0.01)
        intake.setPosition(PositionUnit.DEGREE.of(90.0)) // 140 ticks
        assertEquals(140.0, intake.targetPosition, 1e-9)
        intake.update(0.02)
        assertEquals(1.0, fake.power, 1e-9)
        encoder = 140.0
        assertTrue(intake.atTarget(PositionUnit.DEGREE.of(1.0)))
    }
}
