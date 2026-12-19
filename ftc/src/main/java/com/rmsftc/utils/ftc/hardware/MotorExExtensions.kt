package com.rmsftc.utils.ftc.hardware

import com.qualcomm.robotcore.hardware.DcMotorEx
import com.rmsftc.utils.control.Limiter
import com.rmsftc.utils.control.LimiterConfig
import com.rmsftc.utils.control.PowerCache
import com.rmsftc.utils.control.MotorConfig
import com.rmsftc.utils.control.VelocityController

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
 * limiter built from [config], a default [PowerCache], [motorConfig]
 * (ticksPerRev/maxVelocity — share freely), and [velocityController]
 * (PIDF + SVA feedforward — this motor's own, never share it;
 * `velocity.copy()` for another motor with the same gains).
 *
 * ```kotlin
 * val shooter = hardwareMap.get(DcMotorEx::class.java, "shooter").toMotorEx(
 *     LimiterConfig(),
 *     MotorConfig { it.ticksPerRev.set(560.0) },
 *     VelocityController {
 *         it.p.set(0.001)
 *         it.kS.set(0.05)
 *         it.kV.set(1.0 / 2800.0)
 *     },
 * )
 * // in the loop:
 * shooter.setVelocityRpm(150.0)
 * shooter.update(dtSeconds)
 * val rpm = shooter.velocityRpm
 * ```
 */
fun DcMotorEx.toMotorEx(
    config: LimiterConfig,
    motorConfig: MotorConfig,
    velocityController: VelocityController,
): MotorEx = MotorEx(this, config, motorConfig, velocityController)

/** Wraps this motor in a [MotorEx] with default limiting/caching and [velocityController]. */
fun DcMotorEx.toMotorEx(velocityController: VelocityController): MotorEx =
    MotorEx(this, velocityController)

/** Wraps this motor in a [MotorEx] with default limiting/caching and [motorConfig]. */
fun DcMotorEx.toMotorEx(motorConfig: MotorConfig): MotorEx =
    MotorEx(this, motorConfig)
