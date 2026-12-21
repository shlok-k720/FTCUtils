package com.rmsftc.utils.ftc.hardware

import com.qualcomm.robotcore.hardware.CRServo
import com.qualcomm.robotcore.hardware.Servo
import com.rmsftc.utils.control.LimiterConfig
import com.rmsftc.utils.control.PositionController

/**
 * Wraps this standard servo in a [ServoEx] (position 0..1, limiter,
 * write cache).
 *
 * ```kotlin
 * val claw = hardwareMap.get(Servo::class.java, "claw").toServoEx()
 * claw.setPositionDegrees(90.0)
 * claw.update(dtSeconds)
 * ```
 */
@JvmOverloads
fun Servo.toServoEx(config: LimiterConfig = LimiterConfig()): ServoEx = ServoEx(this, config)

/** Wraps this continuous servo in a [ServoEx] (power -1..1). */
@JvmOverloads
fun CRServo.toServoEx(config: LimiterConfig = LimiterConfig()): ServoEx = ServoEx(this, config)

/** Wraps this continuous servo ready for closed-loop position with [sensor]. */
fun CRServo.toServoEx(
    positionController: PositionController,
    sensor: () -> Double,
): ServoEx = ServoEx(this, LimiterConfig().limiter(),
    com.rmsftc.utils.control.PowerCache(), positionController).also {
    it.setPositionSensor(sensor)
}

