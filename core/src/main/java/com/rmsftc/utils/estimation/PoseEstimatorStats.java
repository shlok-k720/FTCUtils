package com.rmsftc.utils.estimation;

/**
 * A snapshot of what the estimator has done with vision fixes so far:
 * counts per outcome plus the most recent innovation (the gap between
 * the last fix and the estimate at capture time). Handy on telemetry
 * while tuning: many {@code REJECTED_OUTLIER}s usually means the gate
 * is too tight or the frames disagree; a steady innovation in one
 * direction means odometry is drifting that way.
 *
 * <p>Immutable snapshot; call {@code getStats()} again for fresh numbers.
 */
public final class PoseEstimatorStats {

    private final long accepted;
    private final long rejectedOutlier;
    private final long rejectedStale;
    private final long rejectedFuture;
    private final long rejectedDisabled;
    private final long rejectedInvalid;
    private final double lastInnovationInches;
    private final double lastInnovationHeadingRadians;
    private final double lastGateDistance;

    PoseEstimatorStats(long accepted, long rejectedOutlier, long rejectedStale,
                       long rejectedFuture, long rejectedDisabled, long rejectedInvalid,
                       double lastInnovationInches,
                       double lastInnovationHeadingRadians, double lastGateDistance) {
        this.accepted = accepted;
        this.rejectedOutlier = rejectedOutlier;
        this.rejectedStale = rejectedStale;
        this.rejectedFuture = rejectedFuture;
        this.rejectedDisabled = rejectedDisabled;
        this.rejectedInvalid = rejectedInvalid;
        this.lastInnovationInches = lastInnovationInches;
        this.lastInnovationHeadingRadians = lastInnovationHeadingRadians;
        this.lastGateDistance = lastGateDistance;
    }

    public long accepted() {
        return accepted;
    }

    public long rejectedOutlier() {
        return rejectedOutlier;
    }

    public long rejectedStale() {
        return rejectedStale;
    }

    public long rejectedFuture() {
        return rejectedFuture;
    }

    public long rejectedDisabled() {
        return rejectedDisabled;
    }

    public long rejectedInvalid() {
        return rejectedInvalid;
    }

    public long totalRejected() {
        return rejectedOutlier + rejectedStale + rejectedFuture
                + rejectedDisabled + rejectedInvalid;
    }

    /** XY gap of the most recent gated fix, inches (NaN if none yet). */
    public double lastInnovationInches() {
        return lastInnovationInches;
    }

    /** Heading gap of the most recent gated fix, radians, wrapped. */
    public double lastInnovationHeadingRadians() {
        return lastInnovationHeadingRadians;
    }

    /**
     * The most recent fix's gate distance: its innovation measured in
     * combined standard deviations. Compared against the config's gate
     * threshold; NaN if no fix has reached the gate yet.
     */
    public double lastGateDistance() {
        return lastGateDistance;
    }

    @Override
    public String toString() {
        return "PoseEstimatorStats[accepted=" + accepted
                + ", rejectedOutlier=" + rejectedOutlier
                + ", rejectedStale=" + rejectedStale
                + ", rejectedFuture=" + rejectedFuture
                + ", rejectedDisabled=" + rejectedDisabled
                + ", rejectedInvalid=" + rejectedInvalid
                + ", lastInnovation=" + lastInnovationInches + " in / "
                + lastInnovationHeadingRadians + " rad"
                + ", lastGateDistance=" + lastGateDistance + "]";
    }
}
