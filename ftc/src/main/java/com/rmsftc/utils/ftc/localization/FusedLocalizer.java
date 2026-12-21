package com.rmsftc.utils.ftc.localization;

import com.pedropathing.localization.Localizer;
import com.pedropathing.localization.MotionState;
import com.pedropathing.math.Velocity;
import com.rmsftc.utils.Clock;
import com.rmsftc.utils.estimation.KalmanPoseEstimator;
import com.rmsftc.utils.estimation.PoseEstimator;
import com.rmsftc.utils.estimation.PoseEstimatorConfig;
import com.rmsftc.utils.estimation.PoseStdDevs;
import com.rmsftc.utils.estimation.PoseVelocity;
import com.rmsftc.utils.estimation.VisionMeasurement;
import com.rmsftc.utils.estimation.VisionResult;
import com.rmsftc.utils.math.Pose;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A Pedro Pathing {@link Localizer} that wraps another localizer
 * (Pinpoint, dead wheels, ...) and fuses its odometry with absolute
 * vision fixes through a {@link PoseEstimator}. Drop it in wherever
 * Pedro expects a localizer; the follower then drives on the fused
 * pose instead of raw odometry.
 *
 * <pre>{@code
 * FusedLocalizer localizer = new FusedLocalizer(pinpointLocalizer);
 * // each loop, Pedro calls localizer.update() via the follower;
 * // whenever a tag is seen:
 * localizer.addVisionMeasurement(tagPose, captureTimeNanos);
 * }</pre>
 *
 * <p>Fallback: {@link #setFusionEnabled(boolean) setFusionEnabled(false)}
 * makes this a pure passthrough of the wrapped localizer — same pose,
 * same velocity, vision fixes ignored. {@link #setPose} is a hard
 * reset of both the wrapped localizer and the estimator.
 *
 * <p>Velocity reported to Pedro is the wrapped localizer's velocity
 * (odometry measures motion better than differentiating the fused
 * pose); only the pose is fused. Pedro Pathing core is
 * {@code compileOnly} in this module, as elsewhere in FTCUtils:
 * declare Pedro in the robot app, as you already do.
 */
public final class FusedLocalizer implements Localizer {

    private final Localizer odometry;
    private final PoseEstimator estimator;

    /** Wraps {@code odometry} with default estimator tuning. */
    public FusedLocalizer(Localizer odometry) {
        this(odometry, new KalmanPoseEstimator());
    }

    /** Wraps {@code odometry} with the given estimator tuning. */
    public FusedLocalizer(Localizer odometry, PoseEstimatorConfig config) {
        this(odometry, new KalmanPoseEstimator(config));
    }

    /** Wraps {@code odometry} with a caller-built estimator. */
    public FusedLocalizer(Localizer odometry, PoseEstimator estimator) {
        if (odometry == null || estimator == null) {
            throw new IllegalArgumentException("odometry and estimator must not be null");
        }
        this.odometry = odometry;
        this.estimator = estimator;
    }

    @Override
    public void update() {
        odometry.update();
        estimator.updateOdometry(
                Pose.fromPedro(odometry.pose()), Clock.getInstance().nowNanos());
    }

    @Override
    public MotionState state() {
        Velocity velocity = odometry.velocity();
        return MotionState.ofVelocity(estimator.getEstimatedPose(), velocity);
    }

    /**
     * Hard reset: sets the wrapped localizer and snaps the estimator
     * to the same pose, bypassing the vision gate and clamp.
     */
    @Override
    public void setPose(com.pedropathing.math.Pose pose) {
        odometry.setPose(pose);
        estimator.resetPose(Pose.fromPedro(pose));
    }

    /** Resets the wrapped localizer and re-seeds the estimator from it. */
    @Override
    public void reset() {
        odometry.reset();
        estimator.resetPose(Pose.fromPedro(odometry.pose()));
    }

    /** Offers one vision fix; see {@link PoseEstimator}. */
    public VisionResult addVisionMeasurement(VisionMeasurement measurement) {
        return estimator.addVisionMeasurement(measurement);
    }

    /** Offers one vision fix captured at {@code captureTimestampNanos}. */
    public VisionResult addVisionMeasurement(com.pedropathing.math.Pose pose,
                                             long captureTimestampNanos) {
        return estimator.addVisionMeasurement(
                Pose.fromPedro(pose), captureTimestampNanos);
    }

    /** Offers one vision fix with its own std devs. */
    public VisionResult addVisionMeasurement(com.pedropathing.math.Pose pose,
                                             long captureTimestampNanos,
                                             PoseStdDevs stdDevs) {
        return estimator.addVisionMeasurement(
                Pose.fromPedro(pose), captureTimestampNanos, stdDevs);
    }

    /**
     * The fallback flag: {@code false} = pure odometry passthrough,
     * vision ignored. Safe to flip mid-match (e.g. if tags misbehave).
     */
    public void setFusionEnabled(boolean enabled) {
        estimator.setEnabled(enabled);
    }

    public boolean isFusionEnabled() {
        return estimator.isEnabled();
    }

    /** The underlying estimator (stats, std devs, hard resets). */
    public PoseEstimator getEstimator() {
        return estimator;
    }

    /** The wrapped odometry localizer. */
    public Localizer getOdometry() {
        return odometry;
    }

    /** Raw odometry pose, before fusion. */
    public Pose getOdometryPose() {
        return Pose.fromPedro(odometry.pose());
    }

    /** Fused-pose velocity in the field frame (estimator's own). */
    public PoseVelocity getFusedVelocity() {
        return estimator.getVelocity();
    }

    @Override
    public Map<String, Object> debug() {
        Map<String, Object> debug = new LinkedHashMap<>(odometry.debug());
        debug.put("fusedPose", estimator.getEstimatedPose());
        debug.put("fusionEnabled", estimator.isEnabled());
        debug.put("estimatorStdDevs", estimator.getStdDevs());
        debug.put("estimatorStats", estimator.getStats());
        return debug;
    }
}
