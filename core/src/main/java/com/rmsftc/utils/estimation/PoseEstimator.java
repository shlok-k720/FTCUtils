package com.rmsftc.utils.estimation;

import com.rmsftc.utils.math.Pose;

/**
 * Fuses continuous odometry with intermittent absolute vision fixes
 * into one estimated field pose. See the package docs for the frame
 * convention and plain-words definitions.
 *
 * <p>Typical loop:
 * <pre>{@code
 * estimator.updateOdometry(pinpointPose);              // every loop
 * if (tagVisible) {
 *     estimator.addVisionMeasurement(tagPose, captureTimeNanos);
 * }
 * Pose pose = estimator.getEstimatedPose();            // drive with this
 * }</pre>
 *
 * <p>All timestamps are nanoseconds on one shared clock; the
 * no-timestamp overloads read {@code Clock.instance}. Implementations
 * are safe to call from a vision thread and the main loop at once.
 */
public interface PoseEstimator {

    /**
     * Feeds the latest odometry pose (Pinpoint / dead wheels). Call
     * every loop, before reading {@link #getEstimatedPose()}. The
     * estimate moves by however much odometry moved since the last
     * call; the first call only sets the baseline (the estimate starts
     * at the constructor's initial pose, or at this pose if none was
     * given). Non-finite poses are ignored.
     */
    void updateOdometry(Pose odometryPose, long timestampNanos);

    /** {@link #updateOdometry(Pose, long)} stamped with {@code Clock.instance}. */
    void updateOdometry(Pose odometryPose);

    /**
     * Offers one vision fix. It is applied at its capture time (the
     * estimator replays odometry from there to now), gated against
     * outliers, and clamped so it cannot move the estimate by more
     * than the configured maximum. Returns what happened.
     */
    VisionResult addVisionMeasurement(VisionMeasurement measurement);

    /** Convenience for {@link #addVisionMeasurement(VisionMeasurement)}. */
    VisionResult addVisionMeasurement(Pose pose, long captureTimestampNanos);

    /** Convenience with per-fix std devs (e.g. scaled by tag distance). */
    VisionResult addVisionMeasurement(Pose pose, long captureTimestampNanos,
                                      PoseStdDevs stdDevs);

    /** The fused pose, in the shared field frame. A fresh copy. */
    Pose getEstimatedPose();

    /** The most recent raw odometry pose fed in (zero before the first). */
    Pose getOdometryPose();

    /** Current per-axis uncertainty of the estimate (sqrt of variance). */
    PoseStdDevs getStdDevs();

    /** Field-frame velocity of the estimate, from recent odometry motion. */
    PoseVelocity getVelocity();

    /**
     * Hard reset: snap the estimate to a known pose, clear the history,
     * and restart uncertainty at the config's initial std devs. Bypasses
     * the gate and the correction clamp on purpose — this is the
     * "I know where I am" button (start of auto, re-localize button).
     * Odometry keeps its own baseline, so the next odometry update
     * moves the estimate from here by the usual delta.
     */
    void resetPose(Pose pose);

    /**
     * Hard reset straight to a vision fix, bypassing gate and clamp.
     * Use when a fix is known-good (e.g. stationary, tag dead ahead)
     * even though it disagrees with a badly drifted estimate.
     */
    void resetToVision(VisionMeasurement measurement);

    /**
     * The fallback flag. Disabled = pure odometry passthrough: the
     * estimate follows odometry exactly and vision fixes return
     * {@link VisionResult#REJECTED_DISABLED}. Re-enabling keeps the
     * current pose and restarts uncertainty/history from there.
     */
    void setEnabled(boolean enabled);

    boolean isEnabled();

    /** Counts of vision outcomes and the last innovation, for tuning. */
    PoseEstimatorStats getStats();

    PoseEstimatorConfig getConfig();
}
