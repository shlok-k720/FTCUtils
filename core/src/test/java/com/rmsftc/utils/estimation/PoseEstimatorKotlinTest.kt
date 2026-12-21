package com.rmsftc.utils.estimation

import com.rmsftc.utils.math.Pose
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PoseEstimatorKotlinTest {

    @Test
    fun `dsl builds estimator and plusAssign feeds fixes`() {
        val estimator = kalmanPoseEstimator(Pose(72.0, 72.0, 0.0)) {
            visionStdDevs(PoseStdDevs.inchesAndDegrees(0.5, 1.0))
            initialStdDevs(PoseStdDevs.inchesAndDegrees(1.0, 5.0))
            gateThreshold(3.5)
            maxCorrectionInches(4.0)
            maxCorrectionHeadingDegrees(10.0)
        }
        estimator.updateOdometry(Pose(72.0, 72.0, 0.0), 0L)
        estimator += VisionMeasurement.builder(Pose(74.0, 72.0, 0.0), 0L)
            .source(VisionSource.APRIL_TAG)
            .build()
        assertTrue(estimator.estimatedPose.x() > 72.0)
        assertEquals(1L, estimator.stats.accepted())
        assertTrue(estimator.isEnabled)
    }

    @Test
    fun `config dsl and defaults`() {
        val config = poseEstimatorConfig {
            enabled(false)
            historyDurationSeconds(1.0)
        }
        assertEquals(false, config.enabled())
        assertEquals(1.0, config.historyDurationSeconds(), 1e-9)
        val estimator = kalmanPoseEstimator { enabled(false) }
        estimator.updateOdometry(Pose(50.0, 50.0, 0.0), 0L)
        assertEquals(50.0, estimator.estimatedPose.x(), 1e-9)
        assertEquals(
            VisionResult.REJECTED_DISABLED,
            estimator.addVisionMeasurement(Pose(51.0, 50.0, 0.0), 0L)
        )
    }
}
