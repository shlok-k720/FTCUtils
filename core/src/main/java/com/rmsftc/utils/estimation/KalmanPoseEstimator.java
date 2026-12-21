package com.rmsftc.utils.estimation;

import com.pedropathing.utils.Angle;
import com.rmsftc.utils.Clock;
import com.rmsftc.utils.math.Pose;

import java.util.ArrayList;
import java.util.List;

/**
 * The {@link PoseEstimator} implementation: a diagonal Kalman filter
 * (x, y, and heading each filtered on their own axis) with a
 * timestamped history buffer, WPILib-style.
 *
 * <p>How it works, step by step:
 * <ol>
 *   <li>Every odometry update moves the estimate by the same delta
 *       odometry moved, and grows the uncertainty by an amount that
 *       depends on how far the robot travelled (see
 *       {@link PoseEstimatorConfig}).</li>
 *   <li>A vision fix is compared against what the estimate was at the
 *       picture's capture time — looked up (interpolated) in the
 *       history buffer — not against where the robot is now.</li>
 *   <li>If the gap (innovation) is implausibly large for the combined
 *       uncertainty, the fix is rejected as an outlier. Otherwise the
 *       estimate at capture time is pulled toward the fix in
 *       proportion to trust (Kalman gain), clamped to the configured
 *       maximum correction, and odometry is replayed from capture
 *       time to now so the correction lands on the current pose.</li>
 * </ol>
 *
 * <p>Pedro Pathing core is a {@code compileOnly} dependency of this
 * module (the geometry family already works that way): consumers
 * declare Pedro themselves, as they already do.
 *
 * <p>All methods are synchronized, so a vision thread may offer fixes
 * while the main loop feeds odometry.
 */
public final class KalmanPoseEstimator implements PoseEstimator {

    /** Fixes stamped ahead of the newest odometry (clock skew, a
     *  stalled loop, first-call class loading) are applied at the
     *  newest entry instead of rejected, up to this far ahead;
     *  beyond it the clocks clearly disagree. */
    private static final long FUTURE_TOLERANCE_NANOS = 1_000_000_000L;

    private final PoseEstimatorConfig config;
    private final List<Entry> history = new ArrayList<>();

    private boolean enabled;
    private final boolean initialPoseGiven;
    private boolean poseSeeded;
    private Pose estimatedPose;
    private Pose odometryPose;      // null until the first update
    private final double[] variance = new double[3];
    private PoseVelocity velocity = PoseVelocity.zero();
    private long lastOdometryTimestampNanos = Long.MIN_VALUE;

    private long accepted;
    private long rejectedOutlier;
    private long rejectedStale;
    private long rejectedFuture;
    private long rejectedDisabled;
    private long rejectedInvalid;
    private double lastInnovationInches = Double.NaN;
    private double lastInnovationHeadingRadians = Double.NaN;
    private double lastGateDistance = Double.NaN;

    /** Starts at the origin with default tuning. */
    public KalmanPoseEstimator() {
        this(PoseEstimatorConfig.defaults(), Pose.zero(), false);
    }

    /** Starts at the first odometry pose, with the given tuning. */
    public KalmanPoseEstimator(PoseEstimatorConfig config) {
        this(config, Pose.zero(), false);
    }

    /**
     * Starts at {@code initialPose}. The first odometry update sets
     * the odometry baseline without moving the estimate, so the
     * initial pose may differ from odometry's own starting pose.
     */
    public KalmanPoseEstimator(PoseEstimatorConfig config, Pose initialPose) {
        this(config, initialPose, true);
    }

    private KalmanPoseEstimator(PoseEstimatorConfig config, Pose initialPose,
                                boolean initialPoseGiven) {
        if (config == null || initialPose == null) {
            throw new IllegalArgumentException("config and initialPose must not be null");
        }
        this.config = config;
        this.initialPoseGiven = initialPoseGiven;
        this.enabled = config.enabled();
        this.estimatedPose = copy(initialPose);
        resetVarianceToInitial();
    }

    // ---- odometry ---------------------------------------------------

    @Override
    public synchronized void updateOdometry(Pose newOdometryPose, long timestampNanos) {
        if (newOdometryPose == null || !isFinite(newOdometryPose)) {
            return;
        }
        long ts = Math.max(timestampNanos, lastOdometryTimestampNanos);
        if (odometryPose == null) {
            odometryPose = copy(newOdometryPose);
            if (!enabled || !initialPoseGiven && !poseSeeded && accepted == 0) {
                estimatedPose = copy(newOdometryPose);
            }
            pushHistory(ts);
            lastOdometryTimestampNanos = ts;
            return;
        }
        Pose delta = odometryPose.invert().compose(newOdometryPose);
        Pose previousEstimate = estimatedPose;
        if (enabled) {
            estimatedPose = copy(estimatedPose.compose(delta));
            growVariance(variance, delta);
        } else {
            estimatedPose = copy(newOdometryPose);
        }
        odometryPose = copy(newOdometryPose);
        updateVelocity(previousEstimate, ts);
        pushHistory(ts);
        trimHistory(ts);
        lastOdometryTimestampNanos = ts;
    }

    @Override
    public void updateOdometry(Pose odometryPose) {
        updateOdometry(odometryPose, Clock.getInstance().nowNanos());
    }

    // ---- vision -----------------------------------------------------

    @Override
    public synchronized VisionResult addVisionMeasurement(VisionMeasurement measurement) {
        if (measurement == null) {
            rejectedInvalid++;
            return VisionResult.REJECTED_INVALID;
        }
        if (!enabled) {
            rejectedDisabled++;
            return VisionResult.REJECTED_DISABLED;
        }
        Pose measured = measurement.pose();
        boolean[] measuredAxis = {
                Double.isFinite(measured.x()),
                Double.isFinite(measured.y()),
                Double.isFinite(measured.heading())};
        if (!measuredAxis[0] && !measuredAxis[1] && !measuredAxis[2]) {
            rejectedInvalid++;
            return VisionResult.REJECTED_INVALID;
        }

        long captureTs = measurement.captureTimestampNanos();
        if (history.isEmpty()) {
            // No odometry yet: the fix is the best knowledge available.
            estimatedPose = copy(measured);
            PoseStdDevs std = stdDevsFor(measurement);
            for (int axis = 0; axis < 3; axis++) {
                if (measuredAxis[axis]) variance[axis] = std.variance(axis);
            }
            accepted++;
            return VisionResult.ACCEPTED;
        }
        long newestTs = history.get(history.size() - 1).timestampNanos;
        if (captureTs > newestTs + FUTURE_TOLERANCE_NANOS) {
            rejectedFuture++;
            return VisionResult.REJECTED_FUTURE;
        }
        long applyTs = Math.min(captureTs, newestTs);
        if (applyTs < history.get(0).timestampNanos) {
            rejectedStale++;
            return VisionResult.REJECTED_STALE;
        }

        Entry atCapture = interpolateAt(applyTs);
        PoseStdDevs visionStd = stdDevsFor(measurement);
        double[] innovation = {
                measured.x() - atCapture.estimatedPose.x(),
                measured.y() - atCapture.estimatedPose.y(),
                Angle.normalizeSigned(measured.heading() - atCapture.estimatedPose.heading())};

        double gateSum = 0;
        for (int axis = 0; axis < 3; axis++) {
            if (!measuredAxis[axis]) continue;
            double combined = atCapture.variance[axis] + visionStd.variance(axis);
            gateSum += innovation[axis] * innovation[axis] / Math.max(combined, 1e-12);
        }
        double gateDistance = Math.sqrt(gateSum);
        lastInnovationInches = Math.hypot(
                measuredAxis[0] ? innovation[0] : 0,
                measuredAxis[1] ? innovation[1] : 0);
        lastInnovationHeadingRadians = measuredAxis[2] ? innovation[2] : Double.NaN;
        lastGateDistance = gateDistance;
        if (gateDistance > config.gateThreshold()) {
            rejectedOutlier++;
            return VisionResult.REJECTED_OUTLIER;
        }

        // Kalman gain per axis, then clamp the total correction so one
        // fix can never jump the pose by more than the configured cap.
        double[] correction = new double[3];
        double[] gain = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            if (!measuredAxis[axis]) continue;
            double p = atCapture.variance[axis];
            gain[axis] = p / Math.max(p + visionStd.variance(axis), 1e-12);
            correction[axis] = gain[axis] * innovation[axis];
        }
        double xyCorrection = Math.hypot(correction[0], correction[1]);
        double xyScale = xyCorrection > config.maxCorrectionInches()
                ? config.maxCorrectionInches() / xyCorrection : 1.0;
        correction[0] *= xyScale;
        correction[1] *= xyScale;
        gain[0] *= xyScale;
        gain[1] *= xyScale;
        double headingCap = config.maxCorrectionHeadingRadians();
        if (Math.abs(correction[2]) > headingCap) {
            double headingScale = headingCap / Math.abs(correction[2]);
            correction[2] *= headingScale;
            gain[2] *= headingScale;
        }

        Pose corrected = new Pose(
                atCapture.estimatedPose.x() + correction[0],
                atCapture.estimatedPose.y() + correction[1],
                atCapture.estimatedPose.heading() + correction[2]);
        double[] correctedVariance = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            correctedVariance[axis] = (1.0 - gain[axis]) * atCapture.variance[axis];
        }

        replayFrom(applyTs, corrected, atCapture.odometryPose, correctedVariance);
        accepted++;
        return VisionResult.ACCEPTED;
    }

    @Override
    public VisionResult addVisionMeasurement(Pose pose, long captureTimestampNanos) {
        return addVisionMeasurement(VisionMeasurement.of(pose, captureTimestampNanos));
    }

    @Override
    public VisionResult addVisionMeasurement(Pose pose, long captureTimestampNanos,
                                             PoseStdDevs stdDevs) {
        return addVisionMeasurement(
                VisionMeasurement.of(pose, captureTimestampNanos, stdDevs));
    }

    /**
     * Writes the corrected pose at {@code applyTs} into the history
     * and replays every later odometry delta on top of it, so the
     * current estimate (the newest entry) carries the correction.
     */
    private void replayFrom(long applyTs, Pose corrected, Pose odometryAtCapture,
                            double[] correctedVariance) {
        Pose current = corrected;
        Pose previousOdometry = odometryAtCapture;
        double[] currentVariance = correctedVariance.clone();
        boolean inserted = false;
        for (int i = 0; i < history.size(); i++) {
            Entry entry = history.get(i);
            if (entry.timestampNanos < applyTs) continue;
            if (entry.timestampNanos == applyTs) {
                entry.estimatedPose = copy(corrected);
                entry.variance = correctedVariance.clone();
                inserted = true;
                continue;
            }
            if (!inserted) {
                history.add(i, new Entry(applyTs, copy(corrected),
                        copy(odometryAtCapture), correctedVariance.clone()));
                inserted = true;
                i++; // step over the entry just inserted
            }
            Pose delta = previousOdometry.invert().compose(entry.odometryPose);
            current = copy(current.compose(delta));
            growVariance(currentVariance, delta);
            entry.estimatedPose = copy(current);
            entry.variance = currentVariance.clone();
            previousOdometry = entry.odometryPose;
        }
        if (!inserted) {
            history.add(new Entry(applyTs, copy(corrected),
                    copy(odometryAtCapture), correctedVariance.clone()));
        }
        Entry newest = history.get(history.size() - 1);
        estimatedPose = copy(newest.estimatedPose);
        System.arraycopy(newest.variance, 0, variance, 0, 3);
    }

    // ---- reset / enable ----------------------------------------------

    @Override
    public synchronized void resetPose(Pose pose) {
        if (pose == null || !isFinite(pose)) {
            throw new IllegalArgumentException("reset pose must be finite");
        }
        estimatedPose = copy(pose);
        poseSeeded = true;
        resetVarianceToInitial();
        velocity = PoseVelocity.zero();
        history.clear();
        if (odometryPose != null && lastOdometryTimestampNanos != Long.MIN_VALUE) {
            pushHistory(lastOdometryTimestampNanos);
        }
    }

    @Override
    public synchronized void resetToVision(VisionMeasurement measurement) {
        if (measurement == null) {
            throw new IllegalArgumentException("measurement must not be null");
        }
        resetPose(measurement.pose());
        accepted++;
    }

    @Override
    public synchronized void setEnabled(boolean enabled) {
        if (this.enabled == enabled) return;
        this.enabled = enabled;
        if (!enabled) {
            // Fallback: snap to raw odometry and pass it through.
            if (odometryPose != null) estimatedPose = copy(odometryPose);
            history.clear();
            velocity = PoseVelocity.zero();
        } else {
            // Resume fusion from wherever odometry says we are.
            resetVarianceToInitial();
            history.clear();
            if (odometryPose != null && lastOdometryTimestampNanos != Long.MIN_VALUE) {
                pushHistory(lastOdometryTimestampNanos);
            }
        }
    }

    @Override
    public synchronized boolean isEnabled() {
        return enabled;
    }

    // ---- getters ------------------------------------------------------

    @Override
    public synchronized Pose getEstimatedPose() {
        return copy(estimatedPose);
    }

    @Override
    public synchronized Pose getOdometryPose() {
        return odometryPose == null ? Pose.zero() : copy(odometryPose);
    }

    @Override
    public synchronized PoseStdDevs getStdDevs() {
        return new PoseStdDevs(Math.sqrt(variance[0]), Math.sqrt(variance[1]),
                Math.sqrt(variance[2]));
    }

    @Override
    public synchronized PoseVelocity getVelocity() {
        return velocity;
    }

    @Override
    public synchronized PoseEstimatorStats getStats() {
        return new PoseEstimatorStats(accepted, rejectedOutlier, rejectedStale,
                rejectedFuture, rejectedDisabled, rejectedInvalid,
                lastInnovationInches, lastInnovationHeadingRadians, lastGateDistance);
    }

    @Override
    public PoseEstimatorConfig getConfig() {
        return config;
    }

    // ---- internals -----------------------------------------------------

    private static final class Entry {
        final long timestampNanos;
        Pose estimatedPose;
        final Pose odometryPose;
        double[] variance;

        Entry(long timestampNanos, Pose estimatedPose, Pose odometryPose, double[] variance) {
            this.timestampNanos = timestampNanos;
            this.estimatedPose = estimatedPose;
            this.odometryPose = odometryPose;
            this.variance = variance;
        }
    }

    private PoseStdDevs stdDevsFor(VisionMeasurement measurement) {
        return measurement.stdDevs() != null
                ? measurement.stdDevs() : config.visionStdDevs();
    }

    private void resetVarianceToInitial() {
        for (int axis = 0; axis < 3; axis++) {
            variance[axis] = config.initialStdDevs().variance(axis);
        }
    }

    /** Uncertainty growth for one odometry delta (robot-frame). */
    private void growVariance(double[] into, Pose delta) {
        double distance = Math.hypot(delta.x(), delta.y());
        double turn = Math.abs(Angle.normalizeSigned(delta.heading()));
        PoseStdDevs odom = config.odometryStdDevs();
        into[0] += odom.variance(0) * distance;
        into[1] += odom.variance(1) * distance;
        into[2] += odom.variance(2) * (turn + 0.1 * distance);
    }

    private void updateVelocity(Pose previousEstimate, long timestampNanos) {
        long dtNanos = timestampNanos - lastOdometryTimestampNanos;
        if (dtNanos <= 0 || lastOdometryTimestampNanos == Long.MIN_VALUE) {
            return;
        }
        double dt = dtNanos / 1e9;
        velocity = new PoseVelocity(
                (estimatedPose.x() - previousEstimate.x()) / dt,
                (estimatedPose.y() - previousEstimate.y()) / dt,
                Angle.normalizeSigned(
                        estimatedPose.heading() - previousEstimate.heading()) / dt);
    }

    private void pushHistory(long timestampNanos) {
        Entry entry = new Entry(timestampNanos, copy(estimatedPose),
                copy(odometryPose), variance.clone());
        int last = history.size() - 1;
        if (last >= 0 && history.get(last).timestampNanos == timestampNanos) {
            history.set(last, entry);
        } else {
            history.add(entry);
        }
    }

    private void trimHistory(long newestTimestampNanos) {
        long cutoff = newestTimestampNanos
                - (long) (config.historyDurationSeconds() * 1e9);
        while (history.size() > 1 && history.get(0).timestampNanos < cutoff) {
            history.remove(0);
        }
        while (history.size() > config.maxHistoryEntries()) {
            history.remove(0);
        }
    }

    /** Estimate/odometry/variance interpolated at a capture time. */
    private Entry interpolateAt(long timestampNanos) {
        Entry lower = history.get(0);
        for (Entry entry : history) {
            if (entry.timestampNanos == timestampNanos) {
                return new Entry(timestampNanos, copy(entry.estimatedPose),
                        copy(entry.odometryPose), entry.variance.clone());
            }
            if (entry.timestampNanos > timestampNanos) {
                double ratio = (double) (timestampNanos - lower.timestampNanos)
                        / (double) (entry.timestampNanos - lower.timestampNanos);
                double[] interpolatedVariance = new double[3];
                for (int axis = 0; axis < 3; axis++) {
                    interpolatedVariance[axis] = lower.variance[axis]
                            + ratio * (entry.variance[axis] - lower.variance[axis]);
                }
                return new Entry(timestampNanos,
                        Pose.interpolate(lower.estimatedPose, entry.estimatedPose, ratio),
                        Pose.interpolate(lower.odometryPose, entry.odometryPose, ratio),
                        interpolatedVariance);
            }
            lower = entry;
        }
        Entry newest = history.get(history.size() - 1);
        return new Entry(timestampNanos, copy(newest.estimatedPose),
                copy(newest.odometryPose), newest.variance.clone());
    }

    private static Pose copy(Pose pose) {
        return new Pose(pose.x(), pose.y(), pose.heading());
    }

    private static boolean isFinite(Pose pose) {
        return Double.isFinite(pose.x()) && Double.isFinite(pose.y())
                && Double.isFinite(pose.heading());
    }
}
