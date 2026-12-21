package com.rmsftc.utils.control.sysid

import com.rmsftc.utils.control.profile.ProfileConstraints
import com.rmsftc.utils.control.profile.ProfileState
import com.rmsftc.utils.control.profile.ProfileType
import com.rmsftc.utils.control.profile.ProfiledPositionController
import com.rmsftc.utils.control.profile.get
import com.rmsftc.utils.control.profile.profileConstraints
import com.rmsftc.utils.control.profile.sCurveProfile
import com.rmsftc.utils.control.profile.states
import com.rmsftc.utils.control.profile.trapezoidProfile
import com.rmsftc.utils.math.units.basic.AccelerationUnit
import com.rmsftc.utils.math.units.basic.JerkUnit
import com.rmsftc.utils.math.units.basic.PositionUnit
import com.rmsftc.utils.math.units.basic.VelocityUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Kotlin surface: DSLs, typed constraints, profile operators. */
class SysIdProfileKotlinTest {

    @Test
    fun kotlinSysIdWorkflow() {
        val plant = SimulatedMotor(0.05, 1.0 / 2800, 0.0002)
        val config = sysIdConfig {
            allowUnboundedPosition()
            maxPower(0.6)
            quasistaticRampRate(0.05)
            dynamicTimeoutSeconds(3.0)
            cooldownSeconds(0.1)
        }
        val runner = SysIdRunner(plant, config)
        runner.startAll()
        assertEquals(SysIdState.FINISHED, runner.runToCompletion(0.02))
        val result = runner.getData().analyze(sysIdOptions { robustIterations(1) })
        assertEquals(0.05, result.getKS(), 0.01)
        assertEquals(1.0 / 2800, result.getKV(), 1.0 / 2800 * 0.05)
        assertTrue(result.getRSquared() > 0.98)
    }

    @Test
    fun kotlinProfiles() {
        val limits = profileConstraints(
            PositionUnit.ticks(560.0),
            VelocityUnit.RPM.of(200.0),
            AccelerationUnit.RPM_PER_SECOND.of(800.0),
            JerkUnit.ticksPerSecondCubed(560.0).of(60000.0),
        )
        val profile = sCurveProfile(limits, ProfileState.atRest(0.0), 3000.0)
        assertEquals(3000.0, profile[profile.totalTimeSeconds()].position, 1e-6)
        val states = profile.states(0.05)
        assertEquals(3000.0, states.last().position, 1e-6)

        val trap = trapezoidProfile(
            ProfileConstraints.of(2000.0, 8000.0), ProfileState.atRest(0.0), 3000.0)
        assertEquals(1.75, trap.totalTimeSeconds(), 1e-9)

        val controller = ProfiledPositionController(
            ProfileConstraints.of(2000.0, 8000.0, 60000.0), ProfileType.S_CURVE) {
            it.kS.set(0.05)
            it.kV.set(1.0 / 2800)
        }
        controller.setGoal(3000.0, 0.0, 0.0)
        assertTrue(controller.hasGoal())
    }
}
