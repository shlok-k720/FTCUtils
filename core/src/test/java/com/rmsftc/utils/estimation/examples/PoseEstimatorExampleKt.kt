package com.rmsftc.utils.estimation.examples

import com.rmsftc.utils.Clock
import com.rmsftc.utils.estimation.PoseStdDevs
import com.rmsftc.utils.estimation.VisionMeasurement
import com.rmsftc.utils.estimation.VisionSource
import com.rmsftc.utils.estimation.estimatedPose
import com.rmsftc.utils.estimation.kalmanPoseEstimator
import com.rmsftc.utils.estimation.plusAssign
import com.rmsftc.utils.math.Pose

/**
 * Smallest useful pose-estimator wiring, in Kotlin. Compile-checked
 * by the test build; not run as a test. Poses are Pedro-frame inches
 * from the field corner, heading radians CCW from +x.
 */
class PoseEstimatorExampleKt {

    private val estimator = kalmanPoseEstimator(Pose(72.0, 72.0, 0.0)) {
        visionStdDevs(PoseStdDevs.inchesAndDegrees(0.75, 2.0))
        gateThreshold(3.0)
        maxCorrectionInches(4.0)
    }

    /** Call every loop with the latest Pinpoint pose. */
    fun loop(pinpointPose: Pose): Pose {
        estimator.updateOdometry(pinpointPose)
        return estimator.estimatedPose
    }

    /** Call whenever a tag fix arrives, with its capture time. */
    fun onTagFix(tagPose: Pose, captureTimeNanos: Long, tagDistanceInches: Double) {
        // Farther tags are noisier: trust them less.
        val stdDevs = PoseStdDevs.inchesAndDegrees(0.5 + tagDistanceInches * 0.02, 2.0)
        estimator += VisionMeasurement.builder(tagPose, captureTimeNanos)
            .stdDevs(stdDevs)
            .source(VisionSource.APRIL_TAG)
            .build()
    }

    /** Fallback if vision misbehaves mid-match: pure odometry. */
    fun disableFusion() {
        estimator.setEnabled(false)
    }

    /** "I know where I am" button: snap to a known pose. */
    fun relocalize(knownPose: Pose) {
        estimator.resetPose(knownPose)
    }
}

fun main() {
    val example = PoseEstimatorExampleKt()
    println(example.loop(Pose(72.0, 72.0, 0.0)))
    example.onTagFix(Pose(72.4, 71.8, 0.01), Clock.instance.nowNanos(), 36.0)
    println(example.loop(Pose(73.0, 72.0, 0.0)))
}
