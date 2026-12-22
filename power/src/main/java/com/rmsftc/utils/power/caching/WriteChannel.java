package com.rmsftc.utils.power.caching;

import java.util.Objects;
import java.util.function.DoubleConsumer;

/**
 * One named output channel of a {@link WriteCoalescer}: where the
 * value goes ({@code writer}, e.g. {@code motor::setPower}), which
 * hub it lives on (parallel flushing is per-hub), and how eagerly
 * writes are suppressed.
 *
 * <pre>
 * WriteChannel.of("fl", WriteKind.MOTOR, "control", fl::setPower)
 * WriteChannel.builder("claw", WriteKind.SERVO, "expansion", claw::setPosition)
 *         .tolerance(0.002)          // skip position changes below this
 *         .maxRefreshHz(50)          // at most one write per 20 ms
 *         .build()
 * </pre>
 *
 * <p>Defaults mirror PhotonCore's advanced-motor caching: tolerance
 * {@value #DEFAULT_TOLERANCE}, no refresh cap. Tolerance and the
 * refresh cap only ever delay or drop a write whose value is still
 * queued — the newest queued value is never lost, it writes on a
 * later flush once it is due (or immediately via
 * {@link WriteCoalescer#flushForce()}).
 */
public final class WriteChannel {
    public static final double DEFAULT_TOLERANCE = 0.01;
    /** Hub name used when none is given: everything on one hub. */
    public static final String DEFAULT_HUB = "default";

    private final String name;
    private final WriteKind kind;
    private final String hub;
    private final DoubleConsumer writer;
    private final double tolerance;
    private final double minIntervalMillis;
    private final boolean zeroBypass;
    private final int priority;

    private WriteChannel(Builder b) {
        this.name = b.name;
        this.kind = b.kind;
        this.hub = b.hub;
        this.writer = b.writer;
        this.tolerance = b.tolerance;
        this.minIntervalMillis = b.minIntervalMillis;
        this.zeroBypass = b.zeroBypass != null ? b.zeroBypass
                : (b.kind == WriteKind.MOTOR || b.kind == WriteKind.CR_SERVO);
        this.priority = b.priority;
    }

    public static WriteChannel of(String name, WriteKind kind,
                                  DoubleConsumer writer) {
        return builder(name, kind, DEFAULT_HUB, writer).build();
    }

    public static WriteChannel of(String name, WriteKind kind, String hub,
                                  DoubleConsumer writer) {
        return builder(name, kind, hub, writer).build();
    }

    // Kind-named factories: WriteChannel.motor("fl", "control", fl::setPower)

    public static WriteChannel motor(String name, DoubleConsumer writer) {
        return of(name, WriteKind.MOTOR, writer);
    }

    public static WriteChannel motor(String name, String hub,
                                     DoubleConsumer writer) {
        return of(name, WriteKind.MOTOR, hub, writer);
    }

    public static WriteChannel servo(String name, DoubleConsumer writer) {
        return of(name, WriteKind.SERVO, writer);
    }

    public static WriteChannel servo(String name, String hub,
                                     DoubleConsumer writer) {
        return of(name, WriteKind.SERVO, hub, writer);
    }

    public static WriteChannel crServo(String name, DoubleConsumer writer) {
        return of(name, WriteKind.CR_SERVO, writer);
    }

    public static WriteChannel crServo(String name, String hub,
                                       DoubleConsumer writer) {
        return of(name, WriteKind.CR_SERVO, hub, writer);
    }

    public static Builder builder(String name, WriteKind kind, String hub,
                                  DoubleConsumer writer) {
        return new Builder(name, kind, hub, writer);
    }

    public String getName() { return name; }
    public WriteKind getKind() { return kind; }
    public String getHub() { return hub; }
    public DoubleConsumer getWriter() { return writer; }
    public double getTolerance() { return tolerance; }
    /** Minimum milliseconds between writes; 0 = no refresh cap. */
    public double getMinIntervalMillis() { return minIntervalMillis; }
    public boolean isZeroBypass() { return zeroBypass; }
    /** Higher flushes earlier within a hub. */
    public int getPriority() { return priority; }

    public static final class Builder {
        private final String name;
        private final WriteKind kind;
        private final String hub;
        private final DoubleConsumer writer;
        private double tolerance = DEFAULT_TOLERANCE;
        private double minIntervalMillis = 0.0;
        private Boolean zeroBypass;
        private int priority = 0;

        private Builder(String name, WriteKind kind, String hub,
                        DoubleConsumer writer) {
            this.name = requireName(name, "name");
            this.kind = Objects.requireNonNull(kind, "kind");
            this.hub = requireName(hub, "hub");
            this.writer = Objects.requireNonNull(writer, "writer");
        }

        /** Skip writes within this of the last written value. 0 = exact. */
        public Builder tolerance(double tolerance) {
            if (!Double.isFinite(tolerance) || tolerance < 0) {
                throw new IllegalArgumentException(
                        "tolerance must be finite and >= 0");
            }
            this.tolerance = tolerance;
            return this;
        }

        /** Refresh-rate cap: at most one write per this many ms. */
        public Builder minIntervalMillis(double millis) {
            if (!Double.isFinite(millis) || millis < 0) {
                throw new IllegalArgumentException(
                        "minIntervalMillis must be finite and >= 0");
            }
            this.minIntervalMillis = millis;
            return this;
        }

        /** Refresh-rate cap in Hz; {@code <= 0} removes the cap. */
        public Builder maxRefreshHz(double hz) {
            if (Double.isNaN(hz)) {
                throw new IllegalArgumentException("hz must not be NaN");
            }
            this.minIntervalMillis = hz <= 0 ? 0.0 : 1000.0 / hz;
            return this;
        }

        /** Whether exact zero always writes (default: motors/CR servos). */
        public Builder zeroBypass(boolean zeroBypass) {
            this.zeroBypass = zeroBypass;
            return this;
        }

        public Builder priority(int priority) {
            this.priority = priority;
            return this;
        }

        public WriteChannel build() {
            return new WriteChannel(this);
        }

        private static String requireName(String value, String what) {
            Objects.requireNonNull(value, what);
            if (value.trim().isEmpty()) {
                throw new IllegalArgumentException(what + " must not be blank");
            }
            return value;
        }
    }
}
