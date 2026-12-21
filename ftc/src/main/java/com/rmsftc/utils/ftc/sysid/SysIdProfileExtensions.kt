package com.rmsftc.utils.ftc.sysid

import com.rmsftc.utils.control.profile.ProfileConstraints
import com.rmsftc.utils.control.profile.ProfileType
import com.rmsftc.utils.control.profile.ProfiledPositionController
import com.rmsftc.utils.control.sysid.SysIdConfig
import com.rmsftc.utils.control.sysid.SysIdRunner
import com.rmsftc.utils.ftc.hardware.Actuator
import com.rmsftc.utils.ftc.hardware.ProfiledActuatorController

/**
 * Kotlin surface for SysId + profiling on actuators:
 *
 * ```
 * val runner = liftMotor.sysIdRunner(sysIdConfig {
 *     positionBounds(0.0, 3000.0); maxPower(0.6)
 * })
 * val lift = liftMotor.profiledController(
 *     ProfileConstraints.of(2000.0, 8000.0, 60000.0), ProfileType.S_CURVE) {
 *     it.kS.set(0.05); it.kV.set(1.0 / 2800)
 * }
 * ```
 */

/** A SysId runner over this actuator (bounds filled from its limits when unset). */
fun Actuator.sysIdRunner(config: SysIdConfig): SysIdRunner =
    ActuatorSysIdMechanism.runner(this, config)

/** A profiled position controller driving this actuator. */
fun Actuator.profiledController(
    constraints: ProfileConstraints,
    type: ProfileType,
    configure: (ProfiledPositionController) -> Unit = {},
): ProfiledActuatorController =
    ProfiledActuatorController(this, constraints, type, configure)
