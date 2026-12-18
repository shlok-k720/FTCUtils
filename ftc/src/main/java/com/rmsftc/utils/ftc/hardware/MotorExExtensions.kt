package com.rmsftc.utils.ftc.hardware

import com.qualcomm.robotcore.hardware.DcMotorEx
import com.rmsftc.utils.control.Limiter
import com.rmsftc.utils.control.LimiterConfig
import com.rmsftc.utils.control.PowerCache

/**
 * Wraps this motor in a [MotorEx] with its own limiter built from [config]
 * (default: unlimited rate, power in [-1, 1]) and a default [PowerCache].
 *
 * ```kotlin
 * val shooter = hardwareMap.get(DcMotorEx::class.java, "shooter").toMotorEx()
 * // in the loop:
 * shooter.setPower(targetPower)
 * shooter.update(dtSeconds)
 * ```
 */
@JvmOverloads
fun DcMotorEx.toMotorEx(config: LimiterConfig = LimiterConfig(), powerCache: PowerCache = PowerCache()): MotorEx =
    MotorEx(this, config.limiter(), powerCache)

/**
 * Wraps this motor in a [MotorEx] with the given [limiter] and [cache].
 * Both become this motor's own; never share either with another motor
 * (share a [LimiterConfig] instead — see [MotorEx]).
 */
@JvmOverloads
fun DcMotorEx.toMotorEx(limiter: Limiter, cache: PowerCache = PowerCache()): MotorEx =
    MotorEx(this, limiter, cache)
