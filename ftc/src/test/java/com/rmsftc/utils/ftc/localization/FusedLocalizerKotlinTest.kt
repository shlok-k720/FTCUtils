package com.rmsftc.utils.ftc.localization

import com.pedropathing.localization.Localizer
import com.pedropathing.localization.MotionState
import com.pedropathing.math.Pose
import com.pedropathing.math.Velocity
import com.rmsftc.utils.estimation.PoseStdDevs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FusedLocalizerKotlinTest {

    private class FakeLocalizer : Localizer {
        var currentPose: Pose = Pose(72.0, 72.0, 0.0)
        override fun setPose(pose: Pose) {
            currentPose = pose
        }

        override fun state(): MotionState =
            MotionState.ofVelocity(currentPose, Velocity.zero())

        override fun update() {}
        override fun reset() {
            currentPose = Pose.zero()
        }
    }

    @Test
    fun `fused extension wraps a localizer`() {
        val fake = FakeLocalizer()
        val localizer = fake.fused {
            visionStdDevs(PoseStdDevs.inchesAndDegrees(0.5, 1.0))
            initialStdDevs(PoseStdDevs.inchesAndDegrees(1.0, 5.0))
        }
        localizer.update()
        assertEquals(72.0, localizer.pose().x(), 1e-9)
        localizer.addVisionMeasurement(Pose(74.0, 72.0, 0.0), System.nanoTime())
        assertTrue(localizer.pose().x() > 72.0)
        localizer.setFusionEnabled(false)
        assertEquals(72.0, localizer.pose().x(), 1e-9)
    }
}
