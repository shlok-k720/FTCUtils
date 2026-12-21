package com.rmsftc.utils.estimation

import com.rmsftc.utils.math.Pose

/**
 * Kotlin-friendly ways to build and feed a [PoseEstimator]. The Java
 * builder stays the source of truth; these just remove ceremony:
 *
 * ```kotlin
 * val estimator = kalmanPoseEstimator(Pose(72.0, 72.0, 0.0)) {
 *     visionStdDevs(PoseStdDevs.inchesAndDegrees(0.75, 2.0))
 *     gateThreshold(3.5)
 *     maxCorrectionInches(4.0)
 * }
 * estimator.updateOdometry(pinpointPose)
 * estimator += VisionMeasurement.of(tagPose, captureNanos)
 * val pose = estimator.estimatedPose
 * ```
 */

/** Builds a [PoseEstimatorConfig] with a builder block. */
fun poseEstimatorConfig(
    block: PoseEstimatorConfig.Builder.() -> Unit = {}
): PoseEstimatorConfig = PoseEstimatorConfig.builder().apply(block).build()

/** A [KalmanPoseEstimator] starting at the first odometry pose. */
fun kalmanPoseEstimator(
    block: PoseEstimatorConfig.Builder.() -> Unit = {}
): KalmanPoseEstimator = KalmanPoseEstimator(poseEstimatorConfig(block))

/** A [KalmanPoseEstimator] starting at [initialPose]. */
fun kalmanPoseEstimator(
    initialPose: Pose,
    block: PoseEstimatorConfig.Builder.() -> Unit = {}
): KalmanPoseEstimator = KalmanPoseEstimator(poseEstimatorConfig(block), initialPose)

/** The fused pose; same as [PoseEstimator.getEstimatedPose]. */
val PoseEstimator.estimatedPose: Pose
    get() = getEstimatedPose()

/** Offers a vision fix: `estimator += measurement`. */
operator fun PoseEstimator.plusAssign(measurement: VisionMeasurement) {
    addVisionMeasurement(measurement)
}
