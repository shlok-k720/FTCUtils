package com.rmsftc.utils.estimation;

/**
 * Tuning for a {@link PoseEstimator}. Immutable; build with
 * {@link #builder()} or start from {@link #defaults()}.
 *
 * <p>How the numbers are used, in plain words:
 * <ul>
 *   <li><b>Odometry std devs</b> — how much uncertainty odometry adds
 *       as the robot moves. X/Y variance grows by
 *       {@code stdDev^2 * inchesTravelled}; heading variance grows by
 *       {@code stdDev^2 * (radiansTurned + 0.1 * inchesTravelled)}
 *       (driving straight still adds a little heading doubt). Bigger
 *       values = the estimate trusts vision sooner.</li>
 *   <li><b>Vision std devs</b> — how wrong a typical fix is. Smaller =
 *       each fix pulls the estimate harder. Scale per fix via
 *       {@link VisionMeasurement} if far tags are noisier.</li>
 *   <li><b>Initial std devs</b> — uncertainty right after construction
 *       or a hard reset.</li>
 *   <li><b>Gate threshold</b> — a fix is rejected as an outlier when
 *       its innovation exceeds this many combined standard deviations
 *       (estimate uncertainty and vision uncertainty added). 3.0 is a
 *       sane start; raise it if good fixes get rejected after long
 *       vision dropouts, lower it if bad reads slip through. Use
 *       {@link Double#POSITIVE_INFINITY} to disable gating (the
 *       correction clamp still applies).</li>
 *   <li><b>Max correction</b> — hard cap on how far one accepted fix
 *       may move the estimate, whatever the math says. This is the
 *       "never jumps unboundedly" guarantee.</li>
 *   <li><b>History</b> — how far back the estimator remembers poses so
 *       a delayed fix can be applied at capture time. Fixes older
 *       than the buffer are rejected as stale. Two seconds is plenty
 *       for camera latency; the entry cap bounds memory at fast loop
 *       rates.</li>
 * </ul>
 */
public final class PoseEstimatorConfig {

    private final PoseStdDevs odometryStdDevs;
    private final PoseStdDevs visionStdDevs;
    private final PoseStdDevs initialStdDevs;
    private final double gateThreshold;
    private final double maxCorrectionInches;
    private final double maxCorrectionHeadingRadians;
    private final double historyDurationSeconds;
    private final int maxHistoryEntries;
    private final boolean enabled;

    private PoseEstimatorConfig(Builder builder) {
        this.odometryStdDevs = builder.odometryStdDevs;
        this.visionStdDevs = builder.visionStdDevs;
        this.initialStdDevs = builder.initialStdDevs;
        this.gateThreshold = builder.gateThreshold;
        this.maxCorrectionInches = builder.maxCorrectionInches;
        this.maxCorrectionHeadingRadians = builder.maxCorrectionHeadingRadians;
        this.historyDurationSeconds = builder.historyDurationSeconds;
        this.maxHistoryEntries = builder.maxHistoryEntries;
        this.enabled = builder.enabled;
    }

    /** The default tuning (also the builder's starting point). */
    public static PoseEstimatorConfig defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public PoseStdDevs odometryStdDevs() {
        return odometryStdDevs;
    }

    public PoseStdDevs visionStdDevs() {
        return visionStdDevs;
    }

    public PoseStdDevs initialStdDevs() {
        return initialStdDevs;
    }

    public double gateThreshold() {
        return gateThreshold;
    }

    public double maxCorrectionInches() {
        return maxCorrectionInches;
    }

    public double maxCorrectionHeadingRadians() {
        return maxCorrectionHeadingRadians;
    }

    public double historyDurationSeconds() {
        return historyDurationSeconds;
    }

    public int maxHistoryEntries() {
        return maxHistoryEntries;
    }

    /** Whether fusion starts enabled; {@code false} = odometry passthrough. */
    public boolean enabled() {
        return enabled;
    }

    public static final class Builder {
        private PoseStdDevs odometryStdDevs = new PoseStdDevs(0.03, 0.03, 0.02);
        private PoseStdDevs visionStdDevs = PoseStdDevs.inchesAndDegrees(1.0, 3.0);
        private PoseStdDevs initialStdDevs = PoseStdDevs.inchesAndDegrees(0.5, 3.0);
        private double gateThreshold = 3.0;
        private double maxCorrectionInches = 6.0;
        private double maxCorrectionHeadingRadians = Math.toRadians(20.0);
        private double historyDurationSeconds = 2.0;
        private int maxHistoryEntries = 500;
        private boolean enabled = true;

        private Builder() {
        }

        public Builder odometryStdDevs(PoseStdDevs stdDevs) {
            this.odometryStdDevs = require(stdDevs, "odometryStdDevs");
            return this;
        }

        public Builder visionStdDevs(PoseStdDevs stdDevs) {
            this.visionStdDevs = require(stdDevs, "visionStdDevs");
            return this;
        }

        public Builder initialStdDevs(PoseStdDevs stdDevs) {
            this.initialStdDevs = require(stdDevs, "initialStdDevs");
            return this;
        }

        public Builder gateThreshold(double gateThreshold) {
            if (Double.isNaN(gateThreshold) || gateThreshold <= 0) {
                throw new IllegalArgumentException(
                        "gateThreshold must be > 0, was " + gateThreshold);
            }
            this.gateThreshold = gateThreshold;
            return this;
        }

        /** Cap on XY movement from one accepted fix, inches (&gt; 0). */
        public Builder maxCorrectionInches(double maxCorrectionInches) {
            this.maxCorrectionInches = requirePositive(
                    "maxCorrectionInches", maxCorrectionInches);
            return this;
        }

        /** Cap on heading movement from one accepted fix, radians (&gt; 0). */
        public Builder maxCorrectionHeadingRadians(double radians) {
            this.maxCorrectionHeadingRadians = requirePositive(
                    "maxCorrectionHeadingRadians", radians);
            return this;
        }

        /** Same cap, given in degrees. */
        public Builder maxCorrectionHeadingDegrees(double degrees) {
            return maxCorrectionHeadingRadians(Math.toRadians(degrees));
        }

        public Builder historyDurationSeconds(double seconds) {
            this.historyDurationSeconds = requirePositive(
                    "historyDurationSeconds", seconds);
            return this;
        }

        public Builder maxHistoryEntries(int entries) {
            if (entries < 2) {
                throw new IllegalArgumentException(
                        "maxHistoryEntries must be >= 2, was " + entries);
            }
            this.maxHistoryEntries = entries;
            return this;
        }

        /** Start disabled (pure odometry passthrough) when {@code false}. */
        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        public PoseEstimatorConfig build() {
            return new PoseEstimatorConfig(this);
        }

        private static PoseStdDevs require(PoseStdDevs value, String name) {
            if (value == null) {
                throw new IllegalArgumentException(name + " must not be null");
            }
            return value;
        }

        private static double requirePositive(String name, double value) {
            if (Double.isNaN(value) || Double.isInfinite(value) || value <= 0) {
                throw new IllegalArgumentException(
                        name + " must be finite and > 0, was " + value);
            }
            return value;
        }
    }
}
