package com.rmsftc.utils.health;

import java.util.Locale;
import java.util.Objects;

/**
 * One {@link HealthMonitor} sample: status, the numeric value behind
 * it ({@code NaN} when the monitor has no numeric value), its unit,
 * and a human-readable message. Immutable; the registry stamps name,
 * category, and timestamp from the monitor that produced it.
 */
public final class MonitorReading {
    private final String name;
    private final String category;
    private final HealthStatus status;
    private final double value;
    private final String unit;
    private final String message;
    private final long timestampNanos;

    private MonitorReading(Builder builder) {
        this.name = builder.name;
        this.category = builder.category;
        this.status = builder.status;
        this.value = builder.value;
        this.unit = builder.unit;
        this.message = builder.message;
        this.timestampNanos = builder.timestampNanos;
    }

    public static MonitorReading of(String name, HealthStatus status,
                                    double value, String unit, String message) {
        return builder(name, status).value(value).unit(unit).message(message).build();
    }

    public static MonitorReading pass(String name, double value, String unit) {
        return of(name, HealthStatus.PASS, value, unit, "");
    }

    public static MonitorReading warn(String name, double value, String unit, String message) {
        return of(name, HealthStatus.WARN, value, unit, message);
    }

    public static MonitorReading fail(String name, double value, String unit, String message) {
        return of(name, HealthStatus.FAIL, value, unit, message);
    }

    public static MonitorReading unknown(String name, String message) {
        return of(name, HealthStatus.UNKNOWN, Double.NaN, "", message);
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

    /** The sampled value, {@code NaN} when there is none. */
    public double getValue() {
        return value;
    }

    public boolean hasValue() {
        return !Double.isNaN(value);
    }

    public String getUnit() {
        return unit;
    }

    public String getMessage() {
        return message;
    }

    /** Clock nanos of the sample, 0 when not stamped by the registry. */
    public long getTimestampNanos() {
        return timestampNanos;
    }

    public boolean isProblem() {
        return status.isProblem();
    }

    /** One telemetry-ready line: {@code "WARN battery: 11.80 V (below 12.00 V)"}. */
    public String line() {
        StringBuilder out = new StringBuilder();
        out.append(status.name()).append(' ').append(name).append(": ");
        if (hasValue()) {
            out.append(String.format(Locale.ROOT, "%.2f", value));
            if (!unit.isEmpty()) {
                out.append(' ').append(unit);
            }
        } else if (message.isEmpty()) {
            out.append("no reading");
        }
        if (!message.isEmpty()) {
            if (hasValue()) {
                out.append(" (").append(message).append(')');
            } else {
                out.append(message);
            }
        }
        return out.toString();
    }

    MonitorReading stamped(String monitorName, String monitorCategory, long timestamp) {
        return builder(monitorName, status)
                .category(monitorCategory)
                .value(value)
                .unit(unit)
                .message(message)
                .timestampNanos(timestamp)
                .build();
    }

    @Override
    public String toString() {
        return line();
    }

    public static final class Builder {
        private final String name;
        private final HealthStatus status;
        private String category = "general";
        private double value = Double.NaN;
        private String unit = "";
        private String message = "";
        private long timestampNanos;

        private Builder(String name, HealthStatus status) {
            this.name = Objects.requireNonNull(name, "name");
            if (name.trim().isEmpty()) {
                throw new IllegalArgumentException("monitor name must not be blank");
            }
            this.status = Objects.requireNonNull(status, "status");
        }

        public Builder category(String category) {
            this.category = category == null || category.trim().isEmpty()
                    ? "general" : category;
            return this;
        }

        public Builder value(double value) {
            this.value = value;
            return this;
        }

        public Builder unit(String unit) {
            this.unit = unit == null ? "" : unit;
            return this;
        }

        public Builder message(String message) {
            this.message = message == null ? "" : message;
            return this;
        }

        public Builder timestampNanos(long timestampNanos) {
            this.timestampNanos = timestampNanos;
            return this;
        }

        public MonitorReading build() {
            return new MonitorReading(this);
        }
    }
}
