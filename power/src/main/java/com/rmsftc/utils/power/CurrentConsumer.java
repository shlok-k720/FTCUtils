package com.rmsftc.utils.power;

import java.util.Objects;

/**
 * One mechanism's claim on the current budget: a name, a
 * {@link CurrentPriority}, an optional per-consumer cap
 * ({@code maxAmps} — never grant more than this, however much it
 * asks for), and an optional floor ({@code minAmps} — try to grant
 * at least this before proportional sharing, in priority order, so
 * a mechanism that stalls below some current keeps creeping
 * instead of stopping dead).
 *
 * <p>Immutable. Register with {@link CurrentBudget#register}.
 */
public final class CurrentConsumer {
    private final String name;
    private final CurrentPriority priority;
    private final double maxAmps;
    private final double minAmps;

    private CurrentConsumer(Builder b) {
        this.name = Objects.requireNonNull(b.name, "name");
        if (name.trim().isEmpty()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        this.priority = Objects.requireNonNull(b.priority, "priority");
        this.maxAmps = b.maxAmps;
        this.minAmps = b.minAmps;
        if (!(maxAmps > 0)) {
            throw new IllegalArgumentException(
                    "maxAmps must be > 0 (use Double.POSITIVE_INFINITY for no cap)");
        }
        if (!(minAmps >= 0)) {
            throw new IllegalArgumentException("minAmps must be >= 0");
        }
        if (minAmps > maxAmps) {
            throw new IllegalArgumentException("minAmps must not exceed maxAmps");
        }
    }

    /** A {@link CurrentPriority#NORMAL} consumer, no cap, no floor. */
    public static CurrentConsumer of(String name) {
        return of(name, CurrentPriority.NORMAL);
    }

    /** A consumer with no cap and no floor. */
    public static CurrentConsumer of(String name, CurrentPriority priority) {
        return builder(name).priority(priority).build();
    }

    /** A consumer capped at {@code maxAmps}. */
    public static CurrentConsumer of(String name, CurrentPriority priority,
                                     double maxAmps) {
        return builder(name).priority(priority).maxAmps(maxAmps).build();
    }

    // Priority-named factories: CurrentConsumer.critical("drive", 12)
    // instead of spelling the enum at every registration.

    public static CurrentConsumer critical(String name) {
        return of(name, CurrentPriority.CRITICAL);
    }

    public static CurrentConsumer critical(String name, double maxAmps) {
        return of(name, CurrentPriority.CRITICAL, maxAmps);
    }

    public static CurrentConsumer high(String name) {
        return of(name, CurrentPriority.HIGH);
    }

    public static CurrentConsumer high(String name, double maxAmps) {
        return of(name, CurrentPriority.HIGH, maxAmps);
    }

    public static CurrentConsumer normal(String name) {
        return of(name, CurrentPriority.NORMAL);
    }

    public static CurrentConsumer normal(String name, double maxAmps) {
        return of(name, CurrentPriority.NORMAL, maxAmps);
    }

    public static CurrentConsumer low(String name) {
        return of(name, CurrentPriority.LOW);
    }

    public static CurrentConsumer low(String name, double maxAmps) {
        return of(name, CurrentPriority.LOW, maxAmps);
    }

    public static CurrentConsumer sheddable(String name) {
        return of(name, CurrentPriority.SHEDDABLE);
    }

    public static CurrentConsumer sheddable(String name, double maxAmps) {
        return of(name, CurrentPriority.SHEDDABLE, maxAmps);
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    public String getName() { return name; }
    public CurrentPriority getPriority() { return priority; }
    /** Cap in amps; {@code Double.POSITIVE_INFINITY} means no cap. */
    public double getMaxAmps() { return maxAmps; }
    /** Floor in amps granted (budget permitting) before sharing. */
    public double getMinAmps() { return minAmps; }

    @Override public String toString() {
        return "CurrentConsumer{" + name + ", " + priority
                + ", max=" + maxAmps + "A, min=" + minAmps + "A}";
    }

    public static final class Builder {
        private final String name;
        private CurrentPriority priority = CurrentPriority.NORMAL;
        private double maxAmps = Double.POSITIVE_INFINITY;
        private double minAmps = 0;

        private Builder(String name) { this.name = name; }

        public Builder priority(CurrentPriority priority) {
            this.priority = priority; return this;
        }
        public Builder maxAmps(double maxAmps) {
            this.maxAmps = maxAmps; return this;
        }
        public Builder minAmps(double minAmps) {
            this.minAmps = minAmps; return this;
        }
        public CurrentConsumer build() { return new CurrentConsumer(this); }
    }
}
