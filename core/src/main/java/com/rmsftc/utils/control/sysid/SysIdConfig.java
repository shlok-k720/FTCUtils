package com.rmsftc.utils.control.sysid;

import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.PositionUnit;

import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * Settings and safety limits for a SysId characterization run.
 * SysId deliberately drives a mechanism open-loop, so the limits
 * here are not optional decoration: every test is bounded by a
 * timeout, a power cap, and position bounds, and the runner aborts
 * (power to zero, immediately) the moment any bound is crossed, the
 * mechanism stalls against a hard stop, the sensor reads nonsense,
 * or the calling loop stalls.
 *
 * <pre>
 * SysIdConfig config = SysIdConfig.builder()
 *         .positionBounds(0, 3000)        // ticks: abort outside this
 *         .maxPower(0.6)                  // never command more than 60%
 *         .quasistaticRampRate(0.05)      // power per second
 *         .dynamicStepPower(0.5)
 *         .batteryVoltage(() -&gt; 12.6)     // for voltage logging/caps
 *         .build();
 *
 * // Kotlin:
 * // val config = sysIdConfig {
 * //     positionBounds(0.0, 3000.0); maxPower(0.6)
 * // }
 * </pre>
 *
 * <p>Position bounds are <b>required</b> unless
 * {@link Builder#allowUnboundedPosition()} is called explicitly —
 * that opt-out exists for free-spinning mechanisms (a shooter
 * flywheel) that cannot hit a hard stop. When wrapping an
 * {@code Actuator} with position limits already set, the ftc adapter
 * fills the bounds in from those limits if none are set here.
 *
 * <p>Powers are motor power (-1..1), matching what the controllers
 * output; voltage is logged alongside (power &times; battery
 * voltage) and {@link Builder#maxVoltage(double)} caps the command
 * in volts when a battery supplier is given.
 */
public final class SysIdConfig {
    private final double maxPower;
    private final double maxVoltage; // NaN = no voltage cap
    private final DoubleSupplier batteryVoltage; // null = nominal
    private final double nominalVoltage;
    private final double quasistaticRampRate;
    private final double dynamicStepPower;
    private final double quasistaticTimeoutSeconds;
    private final double dynamicTimeoutSeconds;
    private final double positionMin;
    private final double positionMax;
    private final boolean positionBoundsSet;
    private final boolean allowUnboundedPosition;
    private final double positionBoundMargin;
    private final double maxVelocity; // NaN = no velocity cap
    private final double stallPowerThreshold;
    private final double stallVelocityThreshold;
    private final double stallTimeoutSeconds;
    private final double cooldownSeconds;
    private final double maxLoopDtSeconds;

    private SysIdConfig(Builder b) {
        this.maxPower = b.maxPower;
        this.maxVoltage = b.maxVoltage;
        this.batteryVoltage = b.batteryVoltage;
        this.nominalVoltage = b.nominalVoltage;
        this.quasistaticRampRate = b.quasistaticRampRate;
        this.dynamicStepPower = b.dynamicStepPower;
        this.quasistaticTimeoutSeconds = b.quasistaticTimeoutSeconds;
        this.dynamicTimeoutSeconds = b.dynamicTimeoutSeconds;
        this.positionMin = b.positionMin;
        this.positionMax = b.positionMax;
        this.positionBoundsSet = b.positionBoundsSet;
        this.allowUnboundedPosition = b.allowUnboundedPosition;
        this.positionBoundMargin = b.positionBoundMargin;
        this.maxVelocity = b.maxVelocity;
        this.stallPowerThreshold = b.stallPowerThreshold;
        this.stallVelocityThreshold = b.stallVelocityThreshold;
        this.stallTimeoutSeconds = b.stallTimeoutSeconds;
        this.cooldownSeconds = b.cooldownSeconds;
        this.maxLoopDtSeconds = b.maxLoopDtSeconds;
    }

    public static Builder builder() { return new Builder(); }

    /** Battery voltage now: the supplier if given, else the nominal voltage. */
    public double batteryVoltage() {
        if (batteryVoltage != null) {
            double volts = batteryVoltage.getAsDouble();
            if (Double.isFinite(volts) && volts > 0.0) return volts;
        }
        return nominalVoltage;
    }

    /**
     * The largest power magnitude allowed right now: {@code maxPower},
     * further capped by {@code maxVoltage / batteryVoltage} when a
     * voltage cap is set.
     */
    public double powerCap() {
        double cap = maxPower;
        if (Double.isFinite(maxVoltage)) {
            cap = Math.min(cap, maxVoltage / batteryVoltage());
        }
        return Math.max(0.0, Math.min(1.0, cap));
    }

    /** Timeout for one test of {@code type}, in seconds. */
    public double timeoutSeconds(SysIdTestType type) {
        return type == SysIdTestType.QUASISTATIC
                ? quasistaticTimeoutSeconds : dynamicTimeoutSeconds;
    }

    public double getMaxPower() { return maxPower; }
    public double getMaxVoltage() { return maxVoltage; }
    public double getNominalVoltage() { return nominalVoltage; }
    public double getQuasistaticRampRate() { return quasistaticRampRate; }
    public double getDynamicStepPower() { return dynamicStepPower; }
    public double getQuasistaticTimeoutSeconds() { return quasistaticTimeoutSeconds; }
    public double getDynamicTimeoutSeconds() { return dynamicTimeoutSeconds; }
    public double getPositionMin() { return positionMin; }
    public double getPositionMax() { return positionMax; }
    public boolean hasPositionBounds() { return positionBoundsSet; }
    public boolean isAllowUnboundedPosition() { return allowUnboundedPosition; }
    public double getPositionBoundMargin() { return positionBoundMargin; }
    public double getMaxVelocity() { return maxVelocity; }
    public double getStallPowerThreshold() { return stallPowerThreshold; }
    public double getStallVelocityThreshold() { return stallVelocityThreshold; }
    public double getStallTimeoutSeconds() { return stallTimeoutSeconds; }
    public double getCooldownSeconds() { return cooldownSeconds; }
    public double getMaxLoopDtSeconds() { return maxLoopDtSeconds; }

    /** A copy with position bounds filled in (used by the Actuator adapter). */
    public SysIdConfig withPositionBounds(double min, double max) {
        Builder b = toBuilder();
        b.positionBounds(min, max);
        return b.build();
    }

    public Builder toBuilder() {
        Builder b = new Builder();
        b.maxPower = maxPower;
        b.maxVoltage = maxVoltage;
        b.batteryVoltage = batteryVoltage;
        b.nominalVoltage = nominalVoltage;
        b.quasistaticRampRate = quasistaticRampRate;
        b.dynamicStepPower = dynamicStepPower;
        b.quasistaticTimeoutSeconds = quasistaticTimeoutSeconds;
        b.dynamicTimeoutSeconds = dynamicTimeoutSeconds;
        b.positionMin = positionMin;
        b.positionMax = positionMax;
        b.positionBoundsSet = positionBoundsSet;
        b.allowUnboundedPosition = allowUnboundedPosition;
        b.positionBoundMargin = positionBoundMargin;
        b.maxVelocity = maxVelocity;
        b.stallPowerThreshold = stallPowerThreshold;
        b.stallVelocityThreshold = stallVelocityThreshold;
        b.stallTimeoutSeconds = stallTimeoutSeconds;
        b.cooldownSeconds = cooldownSeconds;
        b.maxLoopDtSeconds = maxLoopDtSeconds;
        return b;
    }

    private static double requireRange(double value, double min, double max, String what) {
        if (!Double.isFinite(value) || value < min || value > max) {
            throw new IllegalArgumentException(
                    what + " must be between " + min + " and " + max + ": " + value);
        }
        return value;
    }

    private static double requirePositive(double value, String what) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(what + " must be positive: " + value);
        }
        return value;
    }

    public static final class Builder {
        private double maxPower = 0.6;
        private double maxVoltage = Double.NaN;
        private DoubleSupplier batteryVoltage;
        private double nominalVoltage = 12.0;
        private double quasistaticRampRate = 0.05;
        private double dynamicStepPower = 0.5;
        private double quasistaticTimeoutSeconds = 15.0;
        private double dynamicTimeoutSeconds = 4.0;
        private double positionMin = Double.NEGATIVE_INFINITY;
        private double positionMax = Double.POSITIVE_INFINITY;
        private boolean positionBoundsSet;
        private boolean allowUnboundedPosition;
        private double positionBoundMargin = 0.0;
        private double maxVelocity = Double.NaN;
        private double stallPowerThreshold = 0.25;
        private double stallVelocityThreshold = 1.0;
        private double stallTimeoutSeconds = 0.5;
        private double cooldownSeconds = 0.5;
        private double maxLoopDtSeconds = 0.25;

        /** Hard cap on commanded power magnitude (0..1). Default 0.6. */
        public Builder maxPower(double value) {
            this.maxPower = requireRange(value, 0.01, 1.0, "maxPower"); return this;
        }

        /** Hard cap on commanded voltage; needs a battery voltage to mean anything. */
        public Builder maxVoltage(double volts) {
            this.maxVoltage = requirePositive(volts, "maxVoltage"); return this;
        }

        /** Live battery voltage, for voltage logging and the voltage cap. */
        public Builder batteryVoltage(DoubleSupplier supplier) {
            this.batteryVoltage = Objects.requireNonNull(supplier, "supplier"); return this;
        }

        /** Voltage assumed when no supplier is given. Default 12. */
        public Builder nominalVoltage(double volts) {
            this.nominalVoltage = requirePositive(volts, "nominalVoltage"); return this;
        }

        /**
         * How fast quasistatic power ramps, in power per second.
         * Slower is cleaner data but a longer test. Default 0.05
         * (about 0.6 V/s on a 12 V battery; WPILib defaults to 1 V/s).
         */
        public Builder quasistaticRampRate(double powerPerSecond) {
            this.quasistaticRampRate =
                    requireRange(powerPerSecond, 0.001, 1.0, "quasistaticRampRate");
            return this;
        }

        /** Power stepped to in dynamic tests (capped by maxPower). Default 0.5. */
        public Builder dynamicStepPower(double value) {
            this.dynamicStepPower = requireRange(value, 0.01, 1.0, "dynamicStepPower");
            return this;
        }

        /** Quasistatic test timeout. Default 15 s (ramp to 0.6 at 0.05/s takes 12 s). */
        public Builder quasistaticTimeoutSeconds(double seconds) {
            this.quasistaticTimeoutSeconds =
                    requirePositive(seconds, "quasistaticTimeoutSeconds"); return this;
        }

        /** Dynamic test timeout. Default 4 s. */
        public Builder dynamicTimeoutSeconds(double seconds) {
            this.dynamicTimeoutSeconds =
                    requirePositive(seconds, "dynamicTimeoutSeconds"); return this;
        }

        /**
         * Abort if measured position leaves [{@code min}, {@code max}]
         * (mechanism units). Set these inside the mechanism's real
         * travel, with room to stop.
         */
        public Builder positionBounds(double min, double max) {
            if (!(min < max)) {
                throw new IllegalArgumentException(
                        "positionBounds min must be < max: " + min + ", " + max);
            }
            this.positionMin = min;
            this.positionMax = max;
            this.positionBoundsSet = true;
            return this;
        }

        /** Typed {@link #positionBounds(double, double)}, converted to {@code unit}. */
        public Builder positionBounds(NumericalValue<PositionUnit> min,
                                      NumericalValue<PositionUnit> max,
                                      PositionUnit unit) {
            Objects.requireNonNull(min, "min");
            Objects.requireNonNull(max, "max");
            Objects.requireNonNull(unit, "unit");
            return positionBounds(min.convertTo(unit).getValue(),
                    max.convertTo(unit).getValue());
        }

        /**
         * Explicit opt-out of position bounds, for mechanisms that
         * cannot hit a hard stop (free-spinning flywheels). Timeouts
         * and power caps still apply.
         */
        public Builder allowUnboundedPosition() {
            this.allowUnboundedPosition = true; return this;
        }

        /**
         * Extra safety margin inside the bounds: abort this many units
         * before the bound when moving toward it. Default 0.
         */
        public Builder positionBoundMargin(double margin) {
            if (!Double.isFinite(margin) || margin < 0.0) {
                throw new IllegalArgumentException(
                        "positionBoundMargin must be >= 0: " + margin);
            }
            this.positionBoundMargin = margin; return this;
        }

        /** Abort if |velocity| exceeds this (mechanism units/sec). Default: no cap. */
        public Builder maxVelocity(double value) {
            this.maxVelocity = requirePositive(value, "maxVelocity"); return this;
        }

        /**
         * Hard-stop (stall) detection: once the mechanism has moved,
         * abort if commanded power stays above
         * {@code powerThreshold} while |velocity| stays below
         * {@code velocityThreshold} for {@code timeoutSeconds} — the
         * signature of driving into a stop. Defaults 0.25 power,
         * 1 unit/sec, 0.5 s. Set the timeout to a huge value to
         * effectively disable (not recommended).
         */
        public Builder stallDetection(double powerThreshold, double velocityThreshold,
                                      double timeoutSeconds) {
            this.stallPowerThreshold =
                    requireRange(powerThreshold, 0.0, 1.0, "stallPowerThreshold");
            if (!Double.isFinite(velocityThreshold) || velocityThreshold < 0.0) {
                throw new IllegalArgumentException(
                        "stallVelocityThreshold must be >= 0: " + velocityThreshold);
            }
            this.stallVelocityThreshold = velocityThreshold;
            this.stallTimeoutSeconds = requirePositive(timeoutSeconds, "stallTimeoutSeconds");
            return this;
        }

        /** Power-off pause between tests in a sequence. Default 0.5 s. */
        public Builder cooldownSeconds(double seconds) {
            if (!Double.isFinite(seconds) || seconds < 0.0) {
                throw new IllegalArgumentException(
                        "cooldownSeconds must be >= 0: " + seconds);
            }
            this.cooldownSeconds = seconds; return this;
        }

        /**
         * Watchdog: abort if one loop dt exceeds this — the loop
         * stalled while power was applied. Default 0.25 s.
         */
        public Builder maxLoopDtSeconds(double seconds) {
            this.maxLoopDtSeconds = requirePositive(seconds, "maxLoopDtSeconds");
            return this;
        }

        public SysIdConfig build() {
            return new SysIdConfig(this);
        }
    }
}
