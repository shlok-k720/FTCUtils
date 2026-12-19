package com.rmsftc.utils.ftc.hardware

import com.qualcomm.robotcore.hardware.DcMotorEx
import com.rmsftc.utils.control.Limiter
import com.rmsftc.utils.control.LimiterConfig
import com.rmsftc.utils.control.PowerCache
import com.rmsftc.utils.control.VelocityConfig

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

/**
 * Wraps this motor in a [MotorEx] ready for velocity control: its own
 * limiter built from [config], a default [PowerCache], and a velocity
 * controller (PIDF + SVA feedforward) built from [velocityConfig].
 * Share the configs between motors freely; each motor gets its own
 * limiter and controller.
 *
 * ```kotlin
 * val shooter = hardwareMap.get(DcMotorEx::class.java, "shooter").toMotorEx(
 *     LimiterConfig(),
 *     VelocityConfig {
 *         it.p.set(0.001)
 *         it.kS.set(0.05)
 *         it.kV.set(1.0 / 2800.0)
 *         it.ticksPerRev.set(537.7)
 *     },
 * )
 * // in the loop:
 * shooter.setVelocityRpm(3000.0)
 * shooter.update(dtSeconds)
 * val rpm = shooter.velocityRpm
 * ```
 */
fun DcMotorEx.toMotorEx(config: LimiterConfig, velocityConfig: VelocityConfig): MotorEx =
    MotorEx(this, config, velocityConfig)

/** Wraps this motor in a [MotorEx] with default limiting/caching and [velocityConfig]. */
fun DcMotorEx.toMotorEx(velocityConfig: VelocityConfig): MotorEx =
    MotorEx(this, velocityConfig)
