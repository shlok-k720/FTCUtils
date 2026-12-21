package com.rmsftc.utils.estimation;

import com.rmsftc.utils.math.Pose;

/**
 * One absolute vision fix: where the camera thinks the robot was, when
 * the picture was taken, and how much to trust it.
 *
 * <p>The timestamp matters as much as the pose. Cameras deliver poses
 * late (tens of milliseconds), so the estimator applies the fix at the
 * capture time and replays odometry forward from there — handing over
 * "now" instead of the capture time would correct the wrong place.
 * Timestamps are nanoseconds on the same clock the estimator's
 * odometry updates use (by default {@code Clock.instance}).
 *
 * <p>Any axis may be {@code NaN} to say "the camera did not measure
 * this axis" (common for heading from a single tag); unmeasured axes
 * are left alone. The pose must already be in the estimator's field
 * frame (see the package docs).
 *
 * <p>Immutable; build with {@link #of} or the {@link Builder}.
 */
public final class VisionMeasurement {

    private final Pose pose;
    private final long captureTimestampNanos;
    private final PoseStdDevs stdDevs; // null = use the config default
    private final VisionSource source;

    private VisionMeasurement(Builder builder) {
        this.pose = builder.pose;
        this.captureTimestampNanos = builder.captureTimestampNanos;
        this.stdDevs = builder.stdDevs;
        this.source = builder.source;
    }

    /** A fix with the estimator config's default vision std devs. */
    public static VisionMeasurement of(Pose pose, long captureTimestampNanos) {
        return builder(pose, captureTimestampNanos).build();
    }

    /** A fix with its own std devs (e.g. scaled by tag distance). */
    public static VisionMeasurement of(Pose pose, long captureTimestampNanos,
                                       PoseStdDevs stdDevs) {
        return builder(pose, captureTimestampNanos).stdDevs(stdDevs).build();
    }

    public static Builder builder(Pose pose, long captureTimestampNanos) {
        return new Builder(pose, captureTimestampNanos);
    }

    public Pose pose() {
        return pose;
    }

    public long captureTimestampNanos() {
        return captureTimestampNanos;
    }

    /** Per-fix std devs, or {@code null} to use the config default. */
    public PoseStdDevs stdDevs() {
        return stdDevs;
    }

    public VisionSource source() {
        return source;
    }

    @Override
    public String toString() {
        return "VisionMeasurement[pose=" + pose + ", capturedAt="
                + captureTimestampNanos + " ns, stdDevs=" + stdDevs
                + ", source=" + source + "]";
    }

    public static final class Builder {
        private final Pose pose;
        private final long captureTimestampNanos;
        private PoseStdDevs stdDevs;
        private VisionSource source = VisionSource.UNKNOWN;

        private Builder(Pose pose, long captureTimestampNanos) {
            if (pose == null) {
                throw new IllegalArgumentException("pose must not be null");
            }
            this.pose = pose;
            this.captureTimestampNanos = captureTimestampNanos;
        }

        public Builder stdDevs(PoseStdDevs stdDevs) {
            this.stdDevs = stdDevs;
            return this;
        }

        public Builder source(VisionSource source) {
            if (source == null) {
                throw new IllegalArgumentException("source must not be null");
            }
            this.source = source;
            return this;
        }

        public VisionMeasurement build() {
            return new VisionMeasurement(this);
        }
    }
}
