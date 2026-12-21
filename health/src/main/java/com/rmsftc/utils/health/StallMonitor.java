package com.rmsftc.utils.health;

import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * Jam/stall detector for one mechanism: commanded to move
 * ({@code |power| >= minPower}) but not moving
 * ({@code |velocity| < minVelocity}) for longer than the thresholds
 * allows. Warns after {@code warnAfterSeconds} of stall, fails after
 * {@code failAfterSeconds} — the classic intake/shooter jam that
 * otherwise cooks a motor while the driver holds the trigger.
 *
 * <pre>
 * monitors.add(StallMonitor.builder("shooter-stall")
 *         .power(() -&gt; shooter.getTargetPower())
 *         .velocity(() -&gt; shooter.getVelocityRpm())
 *         .minPower(0.3)
 *         .minVelocity(200)          // RPM
 *         .warnAfterSeconds(0.5)
 *         .failAfterSeconds(1.5)
 *         .build());
 * </pre>
 *
 * <p>The reading value is the current stall duration in seconds (0
 * when moving or uncommanded). A {@code NaN} power/velocity sample
 * reads {@code UNKNOWN} and does not advance the stall timer — a
 * dead encoder is a different fault than a jam. Wire the registry's
 * fault integration and a fail raises {@code monitor:shooter-stall}
 * automatically; stopping the mechanism (power below {@code minPower})
 * clears the timer and the fault.
 */
public final class StallMonitor implements HealthMonitor {
    private final String name;
    private final DoubleSupplier power;
    private final DoubleSupplier velocity;
    private final double minPower;
    private final double minVelocity;
    private final double warnAfterSeconds;
    private final double failAfterSeconds;
    private long stalledSinceNanos;

    private StallMonitor(Builder builder) {
        this.name = builder.name;
        this.power = builder.power;
        this.velocity = builder.velocity;
        this.minPower = builder.minPower;
        this.minVelocity = builder.minVelocity;
        this.warnAfterSeconds = builder.warnAfterSeconds;
        this.failAfterSeconds = builder.failAfterSeconds;
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String category() {
        return "mechanism";
    }

    @Override
    public String description() {
        return "Commanded but not moving (jam/stall) detector";
    }

    @Override
    public synchronized MonitorReading update(long nowNanos) {
        double commanded = power.getAsDouble();
        double speed = velocity.getAsDouble();
        if (Double.isNaN(commanded) || Double.isNaN(speed)) {
            return MonitorReading.unknown(name, "no power/velocity reading (NaN)");
        }
        boolean stalled = Math.abs(commanded) >= minPower
                && Math.abs(speed) < minVelocity;
        if (!stalled) {
            stalledSinceNanos = 0;
            return MonitorReading.pass(name, 0, "s");
        }
        if (stalledSinceNanos == 0) {
            stalledSinceNanos = nowNanos;
        }
        double seconds = Math.max(0, nowNanos - stalledSinceNanos) / 1_000_000_000.0;
        String detail = "power " + HealthChecks.format(commanded, "")
                + ", velocity " + HealthChecks.format(speed, "");
        if (seconds >= failAfterSeconds) {
            return MonitorReading.fail(name, seconds, "s", "stalled: " + detail);
        }
        if (seconds >= warnAfterSeconds) {
            return MonitorReading.warn(name, seconds, "s", "stalling: " + detail);
        }
        return MonitorReading.of(name, HealthStatus.PASS, seconds, "s", detail);
    }

    @Override
    public synchronized void reset() {
        stalledSinceNanos = 0;
    }

    /** True while the mechanism is currently in the stalled condition. */
    public synchronized boolean isStalled() {
        return stalledSinceNanos != 0;
    }

    public static final class Builder {
        private final String name;
        private DoubleSupplier power;
        private DoubleSupplier velocity;
        private double minPower = 0.2;
        private double minVelocity = 1.0;
        private double warnAfterSeconds = 0.5;
        private double failAfterSeconds = 1.5;

        private Builder(String name) {
            this.name = Objects.requireNonNull(name, "name");
            if (name.trim().isEmpty()) {
                throw new IllegalArgumentException("monitor name must not be blank");
            }
        }

        /** Commanded power supplier, -1..1. Required. */
        public Builder power(DoubleSupplier power) {
            this.power = power;
            return this;
        }

        /** Measured velocity supplier, in whatever unit {@link #minVelocity} uses. Required. */
        public Builder velocity(DoubleSupplier velocity) {
            this.velocity = velocity;
            return this;
        }

        /** Below this |power| the mechanism counts as uncommanded. Default 0.2. */
        public Builder minPower(double minPower) {
            this.minPower = minPower;
            return this;
        }

        /** Below this |velocity| the mechanism counts as not moving. Default 1. */
        public Builder minVelocity(double minVelocity) {
            this.minVelocity = minVelocity;
            return this;
        }

        public Builder warnAfterSeconds(double warnAfterSeconds) {
            this.warnAfterSeconds = warnAfterSeconds;
            return this;
        }

        public Builder failAfterSeconds(double failAfterSeconds) {
            this.failAfterSeconds = failAfterSeconds;
            return this;
        }

        public StallMonitor build() {
            Objects.requireNonNull(power, "power supplier is required");
            Objects.requireNonNull(velocity, "velocity supplier is required");
            if (!(minPower > 0 && minPower <= 1)) {
                throw new IllegalArgumentException("minPower must be in (0, 1], got " + minPower);
            }
            if (!(minVelocity > 0)) {
                throw new IllegalArgumentException("minVelocity must be > 0, got " + minVelocity);
            }
            if (!(warnAfterSeconds >= 0 && warnAfterSeconds <= failAfterSeconds)) {
                throw new IllegalArgumentException("need 0 <= warnAfterSeconds ("
                        + warnAfterSeconds + ") <= failAfterSeconds (" + failAfterSeconds + ")");
            }
            return new StallMonitor(this);
        }
    }
}
