package com.rmsftc.utils.ftc.localization

import com.pedropathing.localization.Localizer
import com.rmsftc.utils.estimation.PoseEstimatorConfig
import com.rmsftc.utils.estimation.poseEstimatorConfig

/**
 * Wraps this localizer (Pinpoint, dead wheels, ...) in a
 * [FusedLocalizer] so Pedro drives on the vision-fused pose:
 *
 * ```kotlin
 * val localizer = pinpointLocalizer.fused {
 *     visionStdDevs(PoseStdDevs.inchesAndDegrees(0.75, 2.0))
 * }
 * ```
 */
fun Localizer.fused(
    block: PoseEstimatorConfig.Builder.() -> Unit = {}
): FusedLocalizer = FusedLocalizer(this, poseEstimatorConfig(block))
