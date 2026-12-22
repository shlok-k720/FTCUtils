package com.rmsftc.utils.power;

/**
 * Thresholds and tuning for {@link BrownoutDetector}. Immutable;
 * build with {@link #builder()} or take {@link #defaults()}.
 *
 * <p>Defaults are starting points for a 12 V FTC battery, not
 * measurements of your robot: a healthy pack idles around
 * 12.5–13.5 V and sags under load. Tune {@code warnVoltage} /
 * {@code criticalVoltage} from logged match voltage — set warning
 * where mechanisms start feeling weak, critical safely above the
 * voltage where your hub/controller drops out.
 *
 * <ul>
 *   <li><b>Hysteresis</b> ({@code recoveryHysteresisVolts}): voltage
 *       must climb this far <em>above</em> a threshold before the
 *       state steps back down, so the state does not flap when
 *       voltage hovers on a threshold.</li>
 *   <li><b>Confirmation</b> ({@code confirmSamples} /
 *       {@code recoverySamples}): consecutive samples past a
 *       threshold before the state changes, so one spiky reading
 *       (or one loop of stall current) does not trip it.</li>
 *   <li><b>Smoothing</b> ({@code smoothingAlpha}): exponential
 *       moving average weight for the newest sample, 1.0 = no
 *       smoothing. Thresholds are compared against the smoothed
 *       voltage; the raw sample is still recorded for min/max.</li>
 *   <li><b>Derate factors</b>: the multiplier
 *       {@link BrownoutDetector#derateFactor()} reports per state,
 *       which {@link PowerSystem} feeds into the current budget.</li>
 *   <li><b>Validity window</b>: samples outside
 *       [{@code minValidVoltage}, {@code maxValidVoltage}] or
 *       non-finite are ignored (counted, never acted on) — a
 *       disconnected voltage sensor reading 0 V is a sensor
 *       problem, not a brownout.</li>
 * </ul>
 */
public final class BrownoutConfig {
    private final double warnVoltage;
    private final double criticalVoltage;
    private final double recoveryHysteresisVolts;
    private final int confirmSamples;
    private final int recoverySamples;
    private final double smoothingAlpha;
    private final double warnDerateFactor;
    private final double criticalDerateFactor;
    private final double minValidVoltage;
    private final double maxValidVoltage;
    private final double sagRateWarnVoltsPerSecond;

    private BrownoutConfig(Builder b) {
        this.warnVoltage = b.warnVoltage;
        this.criticalVoltage = b.criticalVoltage;
        this.recoveryHysteresisVolts = b.recoveryHysteresisVolts;
        this.confirmSamples = b.confirmSamples;
        this.recoverySamples = b.recoverySamples;
        this.smoothingAlpha = b.smoothingAlpha;
        this.warnDerateFactor = b.warnDerateFactor;
        this.criticalDerateFactor = b.criticalDerateFactor;
        this.minValidVoltage = b.minValidVoltage;
        this.maxValidVoltage = b.maxValidVoltage;
        this.sagRateWarnVoltsPerSecond = b.sagRateWarnVoltsPerSecond;
        validate();
    }

    private void validate() {
        requireFinite("warnVoltage", warnVoltage);
        requireFinite("criticalVoltage", criticalVoltage);
        if (criticalVoltage >= warnVoltage) {
            throw new IllegalArgumentException("criticalVoltage ("
                    + criticalVoltage + ") must be below warnVoltage ("
                    + warnVoltage + ")");
        }
        if (!(recoveryHysteresisVolts >= 0)) {
            throw new IllegalArgumentException(
                    "recoveryHysteresisVolts must be >= 0");
        }
        if (confirmSamples < 1 || recoverySamples < 1) {
            throw new IllegalArgumentException(
                    "confirmSamples/recoverySamples must be >= 1");
        }
        if (!(smoothingAlpha > 0 && smoothingAlpha <= 1)) {
            throw new IllegalArgumentException(
                    "smoothingAlpha must be in (0, 1]");
        }
        requireFactor("warnDerateFactor", warnDerateFactor);
        requireFactor("criticalDerateFactor", criticalDerateFactor);
        if (criticalDerateFactor > warnDerateFactor) {
            throw new IllegalArgumentException(
                    "criticalDerateFactor must not exceed warnDerateFactor");
        }
        if (!(minValidVoltage < maxValidVoltage)) {
            throw new IllegalArgumentException(
                    "minValidVoltage must be below maxValidVoltage");
        }
        if (!(sagRateWarnVoltsPerSecond >= 0)) {
            throw new IllegalArgumentException(
                    "sagRateWarnVoltsPerSecond must be >= 0 (0 disables)");
        }
    }

    private static void requireFinite(String name, double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
    }

    private static void requireFactor(String name, double value) {
        if (!(value >= 0 && value <= 1)) {
            throw new IllegalArgumentException(name + " must be in [0, 1]");
        }
    }

    /** Default tuning: warn 11.5 V, critical 10.5 V. */
    public static BrownoutConfig defaults() {
        return builder().build();
    }

    /** Thresholds only; every other knob at its default. */
    public static BrownoutConfig of(double warnVoltage,
                                    double criticalVoltage) {
        return builder().thresholds(warnVoltage, criticalVoltage).build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public double getWarnVoltage() { return warnVoltage; }
    public double getCriticalVoltage() { return criticalVoltage; }
    public double getRecoveryHysteresisVolts() { return recoveryHysteresisVolts; }
    public int getConfirmSamples() { return confirmSamples; }
    public int getRecoverySamples() { return recoverySamples; }
    public double getSmoothingAlpha() { return smoothingAlpha; }
    public double getWarnDerateFactor() { return warnDerateFactor; }
    public double getCriticalDerateFactor() { return criticalDerateFactor; }
    public double getMinValidVoltage() { return minValidVoltage; }
    public double getMaxValidVoltage() { return maxValidVoltage; }
    /** Sag rate (V/s, positive = falling) worth flagging; 0 disables. */
    public double getSagRateWarnVoltsPerSecond() {
        return sagRateWarnVoltsPerSecond;
    }

    /** The derate multiplier for a state: 1.0 when normal. */
    public double derateFactorFor(BrownoutState state) {
        switch (state) {
            case CRITICAL: return criticalDerateFactor;
            case WARNING: return warnDerateFactor;
            default: return 1.0;
        }
    }

    public Builder toBuilder() {
        Builder b = new Builder();
        b.warnVoltage = warnVoltage;
        b.criticalVoltage = criticalVoltage;
        b.recoveryHysteresisVolts = recoveryHysteresisVolts;
        b.confirmSamples = confirmSamples;
        b.recoverySamples = recoverySamples;
        b.smoothingAlpha = smoothingAlpha;
        b.warnDerateFactor = warnDerateFactor;
        b.criticalDerateFactor = criticalDerateFactor;
        b.minValidVoltage = minValidVoltage;
        b.maxValidVoltage = maxValidVoltage;
        b.sagRateWarnVoltsPerSecond = sagRateWarnVoltsPerSecond;
        return b;
    }

    @Override public String toString() {
        return "BrownoutConfig{warn=" + warnVoltage + "V, critical="
                + criticalVoltage + "V, hysteresis="
                + recoveryHysteresisVolts + "V, confirm=" + confirmSamples
                + ", recovery=" + recoverySamples + ", alpha="
                + smoothingAlpha + "}";
    }

    public static final class Builder {
        private double warnVoltage = 11.5;
        private double criticalVoltage = 10.5;
        private double recoveryHysteresisVolts = 0.4;
        private int confirmSamples = 3;
        private int recoverySamples = 5;
        private double smoothingAlpha = 0.35;
        private double warnDerateFactor = 0.75;
        private double criticalDerateFactor = 0.45;
        private double minValidVoltage = 5.0;
        private double maxValidVoltage = 20.0;
        private double sagRateWarnVoltsPerSecond = 2.0;

        private Builder() { }

        /** Both thresholds in one call. */
        public Builder thresholds(double warnVoltage,
                                  double criticalVoltage) {
            this.warnVoltage = warnVoltage;
            this.criticalVoltage = criticalVoltage;
            return this;
        }

        public Builder warnVoltage(double volts) {
            this.warnVoltage = volts; return this;
        }
        public Builder criticalVoltage(double volts) {
            this.criticalVoltage = volts; return this;
        }
        public Builder recoveryHysteresisVolts(double volts) {
            this.recoveryHysteresisVolts = volts; return this;
        }
        public Builder confirmSamples(int samples) {
            this.confirmSamples = samples; return this;
        }
        public Builder recoverySamples(int samples) {
            this.recoverySamples = samples; return this;
        }
        public Builder smoothingAlpha(double alpha) {
            this.smoothingAlpha = alpha; return this;
        }
        public Builder warnDerateFactor(double factor) {
            this.warnDerateFactor = factor; return this;
        }
        public Builder criticalDerateFactor(double factor) {
            this.criticalDerateFactor = factor; return this;
        }
        public Builder validVoltageRange(double minVolts, double maxVolts) {
            this.minValidVoltage = minVolts;
            this.maxValidVoltage = maxVolts;
            return this;
        }
        public Builder sagRateWarnVoltsPerSecond(double voltsPerSecond) {
            this.sagRateWarnVoltsPerSecond = voltsPerSecond; return this;
        }
        public BrownoutConfig build() {
            return new BrownoutConfig(this);
        }
    }
}
