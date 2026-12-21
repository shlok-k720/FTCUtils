package com.rmsftc.utils.control

import com.rmsftc.utils.math.units.basic.PositionUnit
import com.rmsftc.utils.math.units.basic.VelocityUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** Kotlin surface for the audit fixes: Pedro forms, units, ownership. */
class ControllerKotlinTest {
    @Test
    fun pedroFormsAndUnits() {
        val v = Controller.pvs(0.001, 1.0 / 2800.0, 0.05)
        // (target, error, velocity): kP*error + kV*target + kS
        assertEquals(0.65, v.evaluateWithVelocity(1400.0, 100.0, 0.0), 1e-12)
        // Error-only: no kV term.
        assertEquals(0.15, v.evaluate(100.0), 1e-12)

        val ticks = PositionUnit.DEGREE.of(90.0).convertTo(PositionUnit.ticks(560.0))
        assertEquals(140.0, ticks.value, 1e-9)
        val tps = VelocityUnit.RPM.of(3000.0)
            .convertTo(VelocityUnit.ticksPerSecond(560.0))
        assertEquals(28000.0, tps.value, 1e-6)
    }

    @Test
    fun ownershipClaim() {
        val c = PositionController { it.setGravityConstant(0.12) }
        c.claimOwnership(this)
        assertThrows(IllegalStateException::class.java) {
            c.claimOwnership(Any())
        }
        assertEquals(0.12, c.copy().gravityFeedforward(0.0), 1e-12)
    }
}
