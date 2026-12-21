package com.rmsftc.utils.estimation;

/**
 * What happened to one vision fix handed to the estimator. Returned by
 * every {@code addVisionMeasurement} call so robot code can log or
 * react (e.g. count rejected fixes on telemetry) instead of guessing.
 */
public enum VisionResult {
    /** The fix passed the gate and corrected the estimate. */
    ACCEPTED,
    /** The fix disagreed with the estimate by more than the gate
     *  allows — almost certainly a bad tag read. Estimate unchanged. */
    REJECTED_OUTLIER,
    /** The picture is older than the history buffer, so the estimator
     *  no longer knows where it believed it was back then. */
    REJECTED_STALE,
    /** The capture timestamp is implausibly far in the future
     *  (clock mismatch between camera and robot code). */
    REJECTED_FUTURE,
    /** The estimator is disabled (odometry passthrough); fixes are
     *  ignored on purpose. */
    REJECTED_DISABLED,
    /** The pose was not usable (every axis NaN, or infinite). */
    REJECTED_INVALID;

    public boolean isAccepted() {
        return this == ACCEPTED;
    }
}
