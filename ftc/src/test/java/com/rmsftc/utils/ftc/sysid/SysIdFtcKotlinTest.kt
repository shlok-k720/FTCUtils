package com.rmsftc.utils.ftc.sysid

import com.rmsftc.utils.control.profile.ProfileConstraints
import com.rmsftc.utils.control.profile.ProfileType
import com.rmsftc.utils.control.sysid.SysIdState
import com.rmsftc.utils.control.sysid.sysIdConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Kotlin extensions over an Actuator. */
class SysIdFtcKotlinTest {

    @Test
    fun kotlinActuatorExtensions() {
        val actuator = SysIdFtcTest.FakeActuator()
        val runner = actuator.sysIdRunner(sysIdConfig {
            allowUnboundedPosition()
            maxPower(0.6)
            dynamicTimeoutSeconds(3.0)
            cooldownSeconds(0.1)
        })
        runner.startAll()
        assertEquals(SysIdState.FINISHED, runner.runToCompletion(0.02))
        assertEquals(0.05, runner.analyze().getKS(), 0.01)

        actuator.plant.setState(0.0, 0.0)
        actuator.positionController.p.set(0.0015)
        val lift = actuator.profiledController(
            ProfileConstraints.of(1500.0, 6000.0, 40000.0), ProfileType.S_CURVE) {
            it.kS.set(0.05)
            it.kV.set(1.0 / 2800)
            it.kA.set(0.0002)
        }
        lift.setGoal(3000.0)
        repeat(500) { lift.update(0.02) }
        assertTrue(lift.atGoal(15.0), "position=${actuator.position}")
    }
}
