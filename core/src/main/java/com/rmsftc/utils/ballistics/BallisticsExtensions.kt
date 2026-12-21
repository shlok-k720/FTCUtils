package com.rmsftc.utils.ballistics

import com.rmsftc.utils.estimation.PoseVelocity
import com.rmsftc.utils.math.Pose
import com.rmsftc.utils.math.units.NumericalValue
import com.rmsftc.utils.math.units.basic.AngleUnit
import com.rmsftc.utils.math.units.basic.DistanceUnit
import com.rmsftc.utils.math.units.basic.TimeUnit

/**
 * Kotlin-friendly ways to build and call the ballistics solver.
 * The Java builders stay the source of truth; these just remove
 * ceremony:
 *
 * ```kotlin
 * val shadow = shadowShooter {
 *     config {
 *         heightsInches(12.0, 38.0)
 *         fixedLaunchAngleDegrees(64.0)
 *         velocityScale(1.08)
 *     }
 *     velocityToleranceInchesPerSecond(4.0)
 * }
 * // in the loop, next to the existing shot code (drives nothing):
 * val comparison = shadow.observe(pose, velocity, goalX, goalY, current)
 * if (!comparison.matches()) telemetry.addData("shadow", comparison.summary())
 * ```
 */

/** Builds a [ShooterConfig] with a builder block. */
fun shooterConfig(block: ShooterConfig.Builder.() -> Unit = {}): ShooterConfig =
    ShooterConfig.builder().apply(block).build()

/** A [ProjectileShooterSolver] with a config builder block. */
fun projectileShooterSolver(
    block: ShooterConfig.Builder.() -> Unit = {},
): ProjectileShooterSolver = ProjectileShooterSolver(shooterConfig(block))

/** Builder receiver for [shadowShooter]: config plus shadow options. */
class ShadowShooterBuilder internal constructor() {
    private var configBlock: ShooterConfig.Builder.() -> Unit = {}
    private var solver: ShooterSolver? = null
    private val optionsBlocks = mutableListOf<ShadowShooter.Builder.() -> Unit>()

    /** Solver tuning; ignored if [solver] is set explicitly. */
    fun config(block: ShooterConfig.Builder.() -> Unit) {
        configBlock = block
    }

    /** Use this solver instead of building one from [config]. */
    fun solver(solver: ShooterSolver) {
        this.solver = solver
    }

    /** Tolerances and logging, applied to [ShadowShooter.Builder]. */
    fun options(block: ShadowShooter.Builder.() -> Unit) {
        optionsBlocks += block
    }

    // Convenience pass-throughs so the common case stays one level deep.
    fun velocityToleranceInchesPerSecond(tolerance: Double) =
        options { velocityToleranceInchesPerSecond(tolerance) }

    fun headingToleranceDegrees(tolerance: Double) =
        options { headingToleranceDegrees(tolerance) }

    fun logIntervalMillis(millis: Long) = options { logIntervalMillis(millis) }

    fun loggingEnabled(enabled: Boolean) = options { loggingEnabled(enabled) }

    internal fun build(): ShadowShooter {
        val actualSolver = solver ?: projectileShooterSolver(configBlock)
        val builder = ShadowShooter.builder(actualSolver)
        optionsBlocks.forEach { builder.apply(it) }
        return builder.build()
    }
}

/** A [ShadowShooter] (solver + comparison + logging; drives nothing). */
fun shadowShooter(block: ShadowShooterBuilder.() -> Unit = {}): ShadowShooter =
    ShadowShooterBuilder().apply(block).build()

/** Typed distance: `72.0.inches`, `1.5.meters`. */
val Double.inches: NumericalValue<DistanceUnit>
    get() = DistanceUnit.INCH.of(this)

val Double.meters: NumericalValue<DistanceUnit>
    get() = DistanceUnit.METER.of(this)

val Double.feet: NumericalValue<DistanceUnit>
    get() = DistanceUnit.FOOT.of(this)

/** Typed angle: `64.0.degrees`. */
val Double.degrees: NumericalValue<AngleUnit>
    get() = AngleUnit.DEGREE.of(this)

val Double.radians: NumericalValue<AngleUnit>
    get() = AngleUnit.RADIAN.of(this)

/** Typed time: `0.8.seconds`. */
val Double.seconds: NumericalValue<TimeUnit>
    get() = TimeUnit.SECOND.of(this)

/** Stationary pose solve: `solver.solve(pose, goalX, goalY)`. */
fun ShooterSolver.solve(robotPose: Pose, targetXInches: Double, targetYInches: Double): ShotSolution =
    solve(robotPose, PoseVelocity.zero(), targetXInches, targetYInches)

/** True when the solver and current command agree within tolerance. */
val ShotComparison.isMatch: Boolean
    get() = matches()
