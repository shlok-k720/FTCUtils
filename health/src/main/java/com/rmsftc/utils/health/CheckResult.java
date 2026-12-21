package com.rmsftc.utils.health;

import java.util.Objects;

/**
 * The immutable outcome of one {@link HealthCheck} run: status, a
 * human-readable message ("12.6 V", "camera not connected"), and —
 * once {@link Preflight} has stamped it — how long the check took and
 * when it ran.
 *
 * <p>Build results with the factories ({@link #pass(String, String)},
 * {@link #warn(String, String)}, {@link #fail(String, String)},
 * {@link #skipped(String, String)}, {@link #unknown(String, String)})
 * or the {@link Builder} when a check wants to set category/required
 * itself. {@code Preflight} normalizes name, category, and required
 * from the registered check, so a result returned from a lambda only
 * really needs a status and a message.
 *
 * <p>{@code required} is the preflight gate: a required {@code FAIL}
 * makes the robot not ready; an optional {@code FAIL} only degrades
 * the overall status to {@code WARN} (a dead LED strip should not
 * bench the robot, a dead drive motor should).
 */
public final class CheckResult {
    private final String name;
    private final String category;
    private final HealthStatus status;
    private final String message;
    private final boolean required;
    private final long durationNanos;
    private final long timestampNanos;

    private CheckResult(Builder builder) {
        this.name = builder.name;
        this.category = builder.category;
        this.status = builder.status;
        this.message = builder.message;
        this.required = builder.required;
        this.durationNanos = builder.durationNanos;
        this.timestampNanos = builder.timestampNanos;
    }

    public static CheckResult pass(String name, String message) {
        return builder(name, HealthStatus.PASS).message(message).build();
    }

    public static CheckResult warn(String name, String message) {
        return builder(name, HealthStatus.WARN).message(message).build();
    }

    public static CheckResult fail(String name, String message) {
        return builder(name, HealthStatus.FAIL).message(message).build();
    }

    public static CheckResult skipped(String name, String message) {
        return builder(name, HealthStatus.SKIPPED).message(message).build();
    }

    public static CheckResult unknown(String name, String message) {
        return builder(name, HealthStatus.UNKNOWN).message(message).build();
    }

    public static Builder builder(String name, HealthStatus status) {
        return new Builder(name, status);
    }

    public String getName() {
        return name;
    }

    public String getCategory() {
        return category;
    }

    public HealthStatus getStatus() {
        return status;
    }

    /** Human-readable detail; never null, may be empty. */
    public String getMessage() {
        return message;
    }

    public boolean isRequired() {
        return required;
    }

    /** How long the check ran, 0 when not stamped by {@link Preflight}. */
    public long getDurationNanos() {
        return durationNanos;
    }

    public double getDurationMillis() {
        return durationNanos / 1_000_000.0;
    }

    /** Clock nanos when the check finished, 0 when not stamped. */
    public long getTimestampNanos() {
        return timestampNanos;
    }

    public boolean isPass() {
        return status == HealthStatus.PASS;
    }

    public boolean isProblem() {
        return status.isProblem();
    }

    /**
     * This result's contribution to a report's overall status: an
     * optional failure degrades to {@code WARN}, an optional unknown
     * is ignored, everything else counts as itself.
     */
    public HealthStatus effectiveStatus() {
        if (required) {
            return status;
        }
        switch (status) {
            case FAIL:
                return HealthStatus.WARN;
            case UNKNOWN:
                return HealthStatus.PASS;
            default:
                return status;
        }
    }

    /** One telemetry-ready line: {@code "FAIL battery — 10.9 V"}. */
    public String line() {
        StringBuilder out = new StringBuilder();
        out.append(status.name()).append(' ').append(name);
        if (!required) {
            out.append(" (optional)");
        }
        if (!message.isEmpty()) {
            out.append(" — ").append(message);
        }
        return out.toString();
    }

    /** A copy stamped by {@link Preflight} with the check's identity. */
    CheckResult stamped(String checkName, String checkCategory,
                        boolean checkRequired, long duration, long timestamp) {
        return builder(checkName, status)
                .category(checkCategory)
                .message(message)
                .required(checkRequired)
                .durationNanos(duration)
                .timestampNanos(timestamp)
                .build();
    }

    @Override
    public String toString() {
        return line();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof CheckResult)) {
            return false;
        }
        CheckResult that = (CheckResult) other;
        return required == that.required
                && durationNanos == that.durationNanos
                && timestampNanos == that.timestampNanos
                && name.equals(that.name)
                && category.equals(that.category)
                && status == that.status
                && message.equals(that.message);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, category, status, message, required,
                durationNanos, timestampNanos);
    }

    public static final class Builder {
        private final String name;
        private final HealthStatus status;
        private String category = "general";
        private String message = "";
        private boolean required = true;
        private long durationNanos;
        private long timestampNanos;

        private Builder(String name, HealthStatus status) {
            this.name = Objects.requireNonNull(name, "name");
            if (name.trim().isEmpty()) {
                throw new IllegalArgumentException("check name must not be blank");
            }
            this.status = Objects.requireNonNull(status, "status");
        }

        public Builder category(String category) {
            this.category = category == null || category.trim().isEmpty()
                    ? "general" : category;
            return this;
        }

        public Builder message(String message) {
            this.message = message == null ? "" : message;
            return this;
        }

        public Builder required(boolean required) {
            this.required = required;
            return this;
        }

        /** Marks the check optional: failure warns, never benches. */
        public Builder optional() {
            return required(false);
        }

        public Builder durationNanos(long durationNanos) {
            this.durationNanos = Math.max(0, durationNanos);
            return this;
        }

        public Builder timestampNanos(long timestampNanos) {
            this.timestampNanos = timestampNanos;
            return this;
        }

        public CheckResult build() {
            return new CheckResult(this);
        }
    }
}
