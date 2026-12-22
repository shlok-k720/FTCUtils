package com.rmsftc.utils.health;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Factories for the common {@link HealthMonitor} shapes. A
 * {@code NaN} sample is a {@code FAIL} reading ("no reading"), the
 * same rule as preflight checks: a sensor that stops reporting
 * mid-match is a problem, not a pass. The one exception is
 * {@link #stale}, where "never updated" is {@code UNKNOWN} until the
 * first frame arrives — then age takes over.
 */
public final class Monitors {

    /** Default current-draw warning threshold, amps (tune to your robot). */
    public static final double DEFAULT_CURRENT_WARN_AMPS = 15.0;

    /** Default current-draw failure threshold, amps (tune to your robot). */
    public static final double DEFAULT_CURRENT_FAIL_AMPS = 18.0;

    /** Default freshness warning age, seconds. */
    public static final double DEFAULT_STALE_WARN_SECONDS = 0.25;

    /** Default freshness failure age, seconds. */
    public static final double DEFAULT_STALE_FAIL_SECONDS = 1.0;

    private Monitors() {
    }

    /** A monitor whose status is any function of the sampled value. */
    public static HealthMonitor value(String name, DoubleSupplier supplier,
                                      Function<Double, HealthStatus> statusOf,
                                      String unit) {
        Objects.requireNonNull(supplier, "supplier");
        Objects.requireNonNull(statusOf, "statusOf");
        return new SimpleMonitor(name, "general", now -> {
            double value = supplier.getAsDouble();
            if (Double.isNaN(value)) {
                return MonitorReading.fail(name, value, unit, "no reading (NaN)");
            }
            HealthStatus status = statusOf.apply(value);
            return MonitorReading.of(name,
                    status == null ? HealthStatus.UNKNOWN : status, value, unit, "");
        });
    }

    /**
     * Low-side threshold (battery, pressure): {@code FAIL} below
     * {@code failBelow}, {@code WARN} below {@code warnBelow}.
     */
    public static HealthMonitor lowThreshold(String name, DoubleSupplier supplier,
                                             double warnBelow, double failBelow,
                                             String unit) {
        Objects.requireNonNull(supplier, "supplier");
        if (!(failBelow <= warnBelow)) {
            throw new IllegalArgumentException(
                    "failBelow (" + failBelow + ") must be <= warnBelow (" + warnBelow + ")");
        }
        return new SimpleMonitor(name, "general", now -> {
            double value = supplier.getAsDouble();
            if (Double.isNaN(value)) {
                return MonitorReading.fail(name, value, unit, "no reading (NaN)");
            }
            if (value < failBelow) {
                return MonitorReading.fail(name, value, unit,
                        "below " + HealthChecks.format(failBelow, unit));
            }
            if (value < warnBelow) {
                return MonitorReading.warn(name, value, unit,
                        "below " + HealthChecks.format(warnBelow, unit));
            }
            return MonitorReading.pass(name, value, unit);
        });
    }

    /**
     * High-side threshold (current draw, temperature, error):
     * {@code FAIL} above {@code failAbove}, {@code WARN} above
     * {@code warnAbove}.
     */
    public static HealthMonitor highThreshold(String name, DoubleSupplier supplier,
                                              double warnAbove, double failAbove,
                                              String unit) {
        Objects.requireNonNull(supplier, "supplier");
        if (!(warnAbove <= failAbove)) {
            throw new IllegalArgumentException(
                    "warnAbove (" + warnAbove + ") must be <= failAbove (" + failAbove + ")");
        }
        return new SimpleMonitor(name, "general", now -> {
            double value = supplier.getAsDouble();
            if (Double.isNaN(value)) {
                return MonitorReading.fail(name, value, unit, "no reading (NaN)");
            }
            if (value > failAbove) {
                return MonitorReading.fail(name, value, unit,
                        "above " + HealthChecks.format(failAbove, unit));
            }
            if (value > warnAbove) {
                return MonitorReading.warn(name, value, unit,
                        "above " + HealthChecks.format(warnAbove, unit));
            }
            return MonitorReading.pass(name, value, unit);
        });
    }

    /** Range monitor: {@code FAIL} outside {@code [min, max]}, {@code WARN} near an edge. */
    public static HealthMonitor range(String name, DoubleSupplier supplier,
                                      double min, double max, double warnMargin,
                                      String unit) {
        Objects.requireNonNull(supplier, "supplier");
        if (!(min <= max)) {
            throw new IllegalArgumentException("min (" + min + ") must be <= max (" + max + ")");
        }
        if (!(warnMargin >= 0)) {
            throw new IllegalArgumentException("warnMargin must be >= 0, got " + warnMargin);
        }
        return new SimpleMonitor(name, "general", now -> {
            double value = supplier.getAsDouble();
            if (Double.isNaN(value)) {
                return MonitorReading.fail(name, value, unit, "no reading (NaN)");
            }
            String range = "[" + HealthChecks.format(min, unit)
                    + ", " + HealthChecks.format(max, unit) + "]";
            if (value < min || value > max) {
                return MonitorReading.fail(name, value, unit, "outside " + range);
            }
            if (value < min + warnMargin || value > max - warnMargin) {
                return MonitorReading.warn(name, value, unit, "near edge of " + range);
            }
            return MonitorReading.pass(name, value, unit);
        });
    }

    /** {@link #lowThreshold} with no unit suffix on the reading. */
    public static HealthMonitor lowThreshold(String name, DoubleSupplier supplier,
                                             double warnBelow, double failBelow) {
        return lowThreshold(name, supplier, warnBelow, failBelow, "");
    }

    /** {@link #highThreshold} with no unit suffix on the reading. */
    public static HealthMonitor highThreshold(String name, DoubleSupplier supplier,
                                              double warnAbove, double failAbove) {
        return highThreshold(name, supplier, warnAbove, failAbove, "");
    }

    /** {@link #range} with no warning margin and no unit suffix. */
    public static HealthMonitor range(String name, DoubleSupplier supplier,
                                      double min, double max) {
        return range(name, supplier, min, max, 0, "");
    }

    /** {@link #range} with a warning margin and no unit suffix. */
    public static HealthMonitor range(String name, DoubleSupplier supplier,
                                      double min, double max, double warnMargin) {
        return range(name, supplier, min, max, warnMargin, "");
    }

    /** Battery voltage, warn below 12 V / fail below 11 V, category {@code power}. */
    public static HealthMonitor batteryVoltage(DoubleSupplier supplier) {
        return batteryVoltage("battery", supplier,
                HealthChecks.DEFAULT_BATTERY_WARN_VOLTS,
                HealthChecks.DEFAULT_BATTERY_FAIL_VOLTS);
    }

    /** Battery voltage with team-chosen thresholds. */
    public static HealthMonitor batteryVoltage(String name, DoubleSupplier supplier,
                                               double warnBelow, double failBelow) {
        return category(lowThreshold(name, supplier, warnBelow, failBelow, "V"), "power");
    }

    /** Current draw in amps, category {@code power}. */
    public static HealthMonitor currentDraw(String name, DoubleSupplier supplier,
                                            double warnAbove, double failAbove) {
        return category(highThreshold(name, supplier, warnAbove, failAbove, "A"), "power");
    }

    /**
     * Current draw named {@code "current"} with the default
     * thresholds (warn above {@link #DEFAULT_CURRENT_WARN_AMPS} A,
     * fail above {@link #DEFAULT_CURRENT_FAIL_AMPS} A).
     */
    public static HealthMonitor currentDraw(DoubleSupplier supplier) {
        return currentDraw("current", supplier);
    }

    /** Current draw with the default thresholds; see {@link #currentDraw(DoubleSupplier)}. */
    public static HealthMonitor currentDraw(String name, DoubleSupplier supplier) {
        return currentDraw(name, supplier,
                DEFAULT_CURRENT_WARN_AMPS, DEFAULT_CURRENT_FAIL_AMPS);
    }

    /** Boolean monitor with default messages ({@code "ok"} / {@code "failed"}). */
    public static HealthMonitor booleanMonitor(String name, BooleanSupplier condition) {
        return booleanMonitor(name, condition, "ok", "failed");
    }

    /** Boolean monitor naming only what failure means; pass reads {@code "ok"}. */
    public static HealthMonitor booleanMonitor(String name, BooleanSupplier condition,
                                               String failMessage) {
        return booleanMonitor(name, condition, "ok", failMessage);
    }

    /** Boolean warn monitor with default messages ({@code "ok"} / {@code "warning"}). */
    public static HealthMonitor booleanWarnMonitor(String name,
                                                   BooleanSupplier condition) {
        return booleanWarnMonitor(name, condition, "ok", "warning");
    }

    /** Boolean warn monitor naming only the warning; pass reads {@code "ok"}. */
    public static HealthMonitor booleanWarnMonitor(String name,
                                                   BooleanSupplier condition,
                                                   String warnMessage) {
        return booleanWarnMonitor(name, condition, "ok", warnMessage);
    }

    /** Loop-time monitor named {@code "loop"} with the default thresholds. */
    public static LoopMonitor loopTime() {
        return new LoopMonitor();
    }

    /** Loop-time monitor named {@code "loop"}; warn/fail on the average, millis. */
    public static LoopMonitor loopTime(double warnMillis, double failMillis) {
        return new LoopMonitor(warnMillis, failMillis);
    }

    /** Loop-time monitor; warn/fail on the average loop time, millis. */
    public static LoopMonitor loopTime(String name, double warnMillis,
                                       double failMillis) {
        return new LoopMonitor(name, warnMillis, failMillis);
    }

    /**
     * Jam/stall detector with the {@link StallMonitor} defaults
     * (min power 0.2, min velocity 1, warn after 0.5 s, fail after
     * 1.5 s). Use the builder when those need tuning.
     */
    public static StallMonitor stall(String name, DoubleSupplier power,
                                     DoubleSupplier velocity) {
        return StallMonitor.builder(name).power(power).velocity(velocity).build();
    }

    /** Jam/stall detector naming the velocity floor, in the velocity's own unit. */
    public static StallMonitor stall(String name, DoubleSupplier power,
                                     DoubleSupplier velocity, double minVelocity) {
        return StallMonitor.builder(name).power(power).velocity(velocity)
                .minVelocity(minVelocity).build();
    }

    /** Passes while the condition holds, fails when it drops (connected, homed, …). */
    public static HealthMonitor booleanMonitor(String name, BooleanSupplier condition,
                                               String okMessage, String failMessage) {
        Objects.requireNonNull(condition, "condition");
        return new SimpleMonitor(name, "general", now -> condition.getAsBoolean()
                ? MonitorReading.of(name, HealthStatus.PASS, Double.NaN, "", okMessage)
                : MonitorReading.of(name, HealthStatus.FAIL, Double.NaN, "", failMessage));
    }

    /** Passes while the condition holds, warns when it drops. */
    public static HealthMonitor booleanWarnMonitor(String name, BooleanSupplier condition,
                                                   String okMessage, String warnMessage) {
        Objects.requireNonNull(condition, "condition");
        return new SimpleMonitor(name, "general", now -> condition.getAsBoolean()
                ? MonitorReading.of(name, HealthStatus.PASS, Double.NaN, "", okMessage)
                : MonitorReading.of(name, HealthStatus.WARN, Double.NaN, "", warnMessage));
    }

    /**
     * Freshness of a timestamped stream (camera frames, vision fixes,
     * sensor packets): age is {@code now - lastUpdateNanos} in the
     * registry clock's epoch. {@code UNKNOWN} while the supplier
     * reports 0 ("nothing yet"), then warn/fail by age in seconds.
     */
    public static HealthMonitor stale(String name, LongSupplier lastUpdateNanos,
                                      double warnAgeSeconds, double failAgeSeconds) {
        Objects.requireNonNull(lastUpdateNanos, "lastUpdateNanos");
        requireAgeOrder(warnAgeSeconds, failAgeSeconds);
        return new SimpleMonitor(name, "general", now -> {
            long last = lastUpdateNanos.getAsLong();
            if (last == 0) {
                return MonitorReading.unknown(name, "never updated");
            }
            double ageSeconds = Math.max(0, now - last) / 1_000_000_000.0;
            return ageReading(name, ageSeconds, warnAgeSeconds, failAgeSeconds);
        });
    }

    /** Freshness when the source already reports its age in seconds. */
    public static HealthMonitor age(String name, DoubleSupplier ageSeconds,
                                    double warnAgeSeconds, double failAgeSeconds) {
        Objects.requireNonNull(ageSeconds, "ageSeconds");
        requireAgeOrder(warnAgeSeconds, failAgeSeconds);
        return new SimpleMonitor(name, "general", now -> {
            double age = ageSeconds.getAsDouble();
            if (Double.isNaN(age)) {
                return MonitorReading.unknown(name, "never updated");
            }
            return ageReading(name, Math.max(0, age), warnAgeSeconds, failAgeSeconds);
        });
    }

    /** {@link #stale} with the default ages (warn 0.25 s, fail 1 s). */
    public static HealthMonitor stale(String name, LongSupplier lastUpdateNanos) {
        return stale(name, lastUpdateNanos,
                DEFAULT_STALE_WARN_SECONDS, DEFAULT_STALE_FAIL_SECONDS);
    }

    /** {@link #age} with the default ages (warn 0.25 s, fail 1 s). */
    public static HealthMonitor age(String name, DoubleSupplier ageSeconds) {
        return age(name, ageSeconds,
                DEFAULT_STALE_WARN_SECONDS, DEFAULT_STALE_FAIL_SECONDS);
    }

    private static MonitorReading ageReading(String name, double ageSeconds,
                                             double warnAgeSeconds, double failAgeSeconds) {
        if (ageSeconds > failAgeSeconds) {
            return MonitorReading.fail(name, ageSeconds, "s",
                    "stale, over " + HealthChecks.format(failAgeSeconds, "s"));
        }
        if (ageSeconds > warnAgeSeconds) {
            return MonitorReading.warn(name, ageSeconds, "s",
                    "stale, over " + HealthChecks.format(warnAgeSeconds, "s"));
        }
        return MonitorReading.pass(name, ageSeconds, "s");
    }

    private static void requireAgeOrder(double warnAgeSeconds, double failAgeSeconds) {
        if (!(warnAgeSeconds >= 0 && warnAgeSeconds <= failAgeSeconds)) {
            throw new IllegalArgumentException("need 0 <= warnAgeSeconds ("
                    + warnAgeSeconds + ") <= failAgeSeconds (" + failAgeSeconds + ")");
        }
    }

    /** The same monitor under a different display category. */
    public static HealthMonitor category(HealthMonitor monitor, String category) {
        Objects.requireNonNull(monitor, "monitor");
        return new HealthMonitor() {
            @Override public String name() { return monitor.name(); }
            @Override public MonitorReading update(long nowNanos) throws Exception {
                return monitor.update(nowNanos);
            }
            @Override public String category() { return category; }
            @Override public String description() { return monitor.description(); }
            @Override public void reset() { monitor.reset(); }
        };
    }

    /** The same monitor with a description for the dashboard/telemetry. */
    public static HealthMonitor described(HealthMonitor monitor, final String description) {
        Objects.requireNonNull(monitor, "monitor");
        return new HealthMonitor() {
            @Override public String name() { return monitor.name(); }
            @Override public MonitorReading update(long nowNanos) throws Exception {
                return monitor.update(nowNanos);
            }
            @Override public String category() { return monitor.category(); }
            @Override public String description() {
                return description == null ? "" : description;
            }
            @Override public void reset() { monitor.reset(); }
        };
    }

    interface Body {
        MonitorReading sample(long nowNanos) throws Exception;
    }

    static final class SimpleMonitor implements HealthMonitor {
        private final String name;
        private final String category;
        private final Body body;

        SimpleMonitor(String name, String category, Body body) {
            this.name = Objects.requireNonNull(name, "name");
            if (name.trim().isEmpty()) {
                throw new IllegalArgumentException("monitor name must not be blank");
            }
            this.category = category == null || category.trim().isEmpty()
                    ? "general" : category;
            this.body = Objects.requireNonNull(body, "body");
        }

        @Override public String name() { return name; }
        @Override public MonitorReading update(long nowNanos) throws Exception {
            return body.sample(nowNanos);
        }
        @Override public String category() { return category; }
    }
}
