package com.rmsftc.utils.ballistics

import com.rmsftc.utils.estimation.PoseVelocity
import com.rmsftc.utils.math.Pose
import com.rmsftc.utils.math.units.basic.DistanceUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BallisticsKotlinTest {

    @Test
    fun `dsl builds shadow shooter and observes without driving`() {
        val shadow = shadowShooter {
            config {
                heightsInches(12.0, 38.0)
                fixedLaunchAngle(64.0.degrees)
                launchOffsetInches(6.0, 0.0)
                velocityScale(1.08)
            }
            velocityToleranceInchesPerSecond(4.0)
            headingToleranceDegrees(1.5)
            loggingEnabled(false)
        }
        val pose = Pose(24.0, 72.0, 0.0)
        val velocity = PoseVelocity(0.0, 30.0, 0.0)
        val current = CurrentShot.velocityAndHeading(300.0, 0.0)

        val comparison = shadow.observe(pose, velocity, 120.0, 72.0, current)
        assertTrue(comparison.solution().feasible(), comparison.summary())
        assertTrue(comparison.solution().leadOffsetInches() > 0.0)
        assertSame(current, shadow.passThrough(pose, velocity, 120.0, 72.0, current))
        assertEquals(2L, shadow.stats().comparisons())
    }

    @Test
    fun `typed units and stationary solve extension`() {
        val solver = projectileShooterSolver {
            launchHeight(1.0.feet)
            targetHeight(38.0.inches)
            fixedLaunchAngleDegrees(64.0)
        }
        val byDistance = solver.solveForVelocity(8.0.feet)
        assertTrue(byDistance.feasible(), byDistance.toString())
        assertEquals(
            8.0,
            byDistance.distance().convertTo(DistanceUnit.FOOT).value,
            0.01,
        )
        assertEquals(64.0, byDistance.launchAngleDegrees(), 1e-12)

        val byPose = solver.solve(Pose(24.0, 72.0, 0.0), 120.0, 72.0)
        assertTrue(byPose.feasible(), byPose.toString())
        assertEquals(96.0, byPose.distanceInches(), 1e-9)
    }

    @Test
    fun `config dsl defaults`() {
        val config = shooterConfig { }
        assertEquals(45.0, config.fixedLaunchAngleDegrees(), 1e-12)
        assertEquals(1.0, config.velocityScale(), 1e-12)
    }
}
