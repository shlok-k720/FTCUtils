package com.rmsftc.utils.control.profile

import com.rmsftc.utils.math.units.NumericalValue
import com.rmsftc.utils.math.units.basic.AccelerationUnit
import com.rmsftc.utils.math.units.basic.JerkUnit
import com.rmsftc.utils.math.units.basic.PositionUnit
import com.rmsftc.utils.math.units.basic.VelocityUnit

/**
 * Kotlin surface for motion profiling. The Java classes are already
 * usable from Kotlin; these add typed-unit constraint building and
 * sampling in idiomatic form:
 *
 * ```
 * val limits = profileConstraints(
 *     PositionUnit.ticks(560.0),
 *     VelocityUnit.RPM.of(200.0),
 *     AccelerationUnit.RPM_PER_SECOND.of(800.0),
 *     JerkUnit.ticksPerSecondCubed(560.0).of(60000.0),
 * )
 * val profile = sCurveProfile(limits, ProfileState.atRest(0.0), 3000.0)
 * val states = profile.states(0.02)
 * ```
 */

/** Typed S-curve constraints, converted into [positionUnit]'s family. */
fun profileConstraints(
    positionUnit: PositionUnit,
    maxVelocity: NumericalValue<VelocityUnit>,
    maxAcceleration: NumericalValue<AccelerationUnit>,
    maxJerk: NumericalValue<JerkUnit>,
): ProfileConstraints =
    ProfileConstraints(positionUnit, maxVelocity, maxAcceleration, maxJerk)

/** Typed trapezoid constraints (no jerk limit). */
fun profileConstraints(
    positionUnit: PositionUnit,
    maxVelocity: NumericalValue<VelocityUnit>,
    maxAcceleration: NumericalValue<AccelerationUnit>,
): ProfileConstraints = ProfileConstraints.of(positionUnit, maxVelocity, maxAcceleration)

/** Plans a trapezoid profile from [start] to rest at [goalPosition]. */
fun trapezoidProfile(
    constraints: ProfileConstraints,
    start: ProfileState,
    goalPosition: Double,
): TrapezoidProfile = TrapezoidProfile(constraints, start, goalPosition)

/** Plans an S-curve profile from [start] to rest at [goalPosition]. */
fun sCurveProfile(
    constraints: ProfileConstraints,
    start: ProfileState,
    goalPosition: Double,
): SCurveProfile = SCurveProfile(constraints, start, goalPosition)

/** The whole move sampled every [dtSeconds], including the exact end state. */
fun MotionProfile.states(dtSeconds: Double): List<ProfileState> = sample(dtSeconds)

/** Where the profile is [timeSeconds] in; same as [MotionProfile.calculate]. */
operator fun MotionProfile.get(timeSeconds: Double): ProfileState = calculate(timeSeconds)
