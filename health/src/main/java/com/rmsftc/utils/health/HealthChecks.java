package com.rmsftc.utils.health;

import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * Factories for the common {@link HealthCheck} shapes, so most
 * preflight registration is one line per check:
 *
 * <pre>
 * Preflight preflight = new Preflight()
 *         .add(HealthChecks.atLeast("battery",
 *                 () -&gt; voltage.getVoltage(), 12.0, 11.0, "V"))
 *         .add(HealthChecks.booleanCheck("camera",
 *                 () -&gt; camera.isConnected(), "connected", "not connected"))
 *         .add(HealthChecks.optional(HealthChecks.booleanCheck("leds",
 *                 () -&gt; leds.isConnected(), "connected", "not connected")));
 * </pre>
 *
 * <p>A {@code NaN} reading is a {@code FAIL} ("no reading"), never a
 * pass: a sensor returning NaN before a match is exactly what
 * preflight exists to catch. Exceptions from a supplier propagate to
 * {@link Preflight}, which turns them into {@code FAIL} results.
 */
public final class HealthChecks {

    /** Default battery warning threshold, volts: warn below this. */
    public static final double DEFAULT_BATTERY_WARN_VOLTS = 12.0;

    /** Default battery failure threshold, volts: fail below this. */
    public static final double DEFAULT_BATTERY_FAIL_VOLTS = 11.0;

    private HealthChecks() {
    }

    /** A check from any callable returning a full result. */
    public static HealthCheck of(String name, Callable<CheckResult> body) {
        return new SimpleCheck(name, "general", true, body);
    }

    /** A check with a category and required flag. */
    public static HealthCheck of(String name, String category, boolean required,
                                 Callable<CheckResult> body) {
        return new SimpleCheck(name, category, required, body);
    }

    /** Passes when the condition holds, fails when it does not. */
    public static HealthCheck booleanCheck(String name, BooleanSupplier condition,
                                           String passMessage, String failMessage) {
        Objects.requireNonNull(condition, "condition");
        return of(name, () -> condition.getAsBoolean()
                ? CheckResult.pass(name, passMessage)
                : CheckResult.fail(name, failMessage));
    }

    /** Boolean check with default messages ({@code "ok"} / {@code "failed"}). */
    public static HealthCheck booleanCheck(String name, BooleanSupplier condition) {
        return booleanCheck(name, condition, "ok", "failed");
    }

    /** Boolean check naming only what failure means; pass reads {@code "ok"}. */
    public static HealthCheck booleanCheck(String name, BooleanSupplier condition,
                                           String failMessage) {
        return booleanCheck(name, condition, "ok", failMessage);
    }

    /** Passes when the condition holds, warns (never fails) otherwise. */
    public static HealthCheck booleanWarnCheck(String name, BooleanSupplier condition,
                                               String passMessage, String warnMessage) {
        Objects.requireNonNull(condition, "condition");
        return of(name, () -> condition.getAsBoolean()
                ? CheckResult.pass(name, passMessage)
                : CheckResult.warn(name, warnMessage));
    }

    /** Boolean warn check with default messages ({@code "ok"} / {@code "warning"}). */
    public static HealthCheck booleanWarnCheck(String name, BooleanSupplier condition) {
        return booleanWarnCheck(name, condition, "ok", "warning");
    }

    /** Boolean warn check naming only the warning; pass reads {@code "ok"}. */
    public static HealthCheck booleanWarnCheck(String name, BooleanSupplier condition,
                                               String warnMessage) {
        return booleanWarnCheck(name, condition, "ok", warnMessage);
    }

    /**
     * Optional boolean check in one call — the common
     * {@code optional(booleanCheck(...))} nesting, flattened. Failure
     * warns instead of benching the robot.
     */
    public static HealthCheck optionalBooleanCheck(String name,
                                                   BooleanSupplier condition) {
        return optional(booleanCheck(name, condition));
    }

    /** Optional boolean check naming what failure means. */
    public static HealthCheck optionalBooleanCheck(String name,
                                                   BooleanSupplier condition,
                                                   String failMessage) {
        return optional(booleanCheck(name, condition, failMessage));
    }

    /** Passes when the supplier returns non-null; failure reads {@code "missing"}. */
    public static HealthCheck notNull(String name, Supplier<?> supplier) {
        return notNull(name, supplier, "missing");
    }

    /** Passes when the supplier returns non-null (device found, config loaded). */
    public static HealthCheck notNull(String name, Supplier<?> supplier,
                                      String failMessage) {
        Objects.requireNonNull(supplier, "supplier");
        return of(name, () -> supplier.get() != null
                ? CheckResult.pass(name, "present")
                : CheckResult.fail(name, failMessage));
    }

    /** Passes when the supplied text equals {@code expected} (alliance, start pose). */
    public static HealthCheck valueEquals(String name, Supplier<String> supplier,
                                          String expected) {
        Objects.requireNonNull(supplier, "supplier");
        Objects.requireNonNull(expected, "expected");
        return of(name, () -> {
            String actual = supplier.get();
            return expected.equals(actual)
                    ? CheckResult.pass(name, actual)
                    : CheckResult.fail(name, "expected " + expected
                            + " but was " + (actual == null ? "null" : actual));
        });
    }

    /**
     * Low-side threshold (battery voltage, air pressure): {@code FAIL}
     * below {@code failBelow}, {@code WARN} below {@code warnBelow},
     * {@code PASS} at or above it. Requires
     * {@code failBelow <= warnBelow}.
     */
    public static HealthCheck atLeast(String name, DoubleSupplier supplier,
                                      double warnBelow, double failBelow, String unit) {
        Objects.requireNonNull(supplier, "supplier");
        if (!(failBelow <= warnBelow)) {
            throw new IllegalArgumentException(
                    "failBelow (" + failBelow + ") must be <= warnBelow (" + warnBelow + ")");
        }
        return of(name, () -> {
            double value = supplier.getAsDouble();
            if (Double.isNaN(value)) {
                return CheckResult.fail(name, "no reading (NaN)");
            }
            String reading = format(value, unit);
            if (value < failBelow) {
                return CheckResult.fail(name, reading + " (below " + format(failBelow, unit) + ")");
            }
            if (value < warnBelow) {
                return CheckResult.warn(name, reading + " (below " + format(warnBelow, unit) + ")");
            }
            return CheckResult.pass(name, reading);
        });
    }

    /**
     * High-side threshold (current draw, temperature): {@code FAIL}
     * above {@code failAbove}, {@code WARN} above {@code warnAbove}.
     * Requires {@code warnAbove <= failAbove}.
     */
    public static HealthCheck atMost(String name, DoubleSupplier supplier,
                                     double warnAbove, double failAbove, String unit) {
        Objects.requireNonNull(supplier, "supplier");
        if (!(warnAbove <= failAbove)) {
            throw new IllegalArgumentException(
                    "warnAbove (" + warnAbove + ") must be <= failAbove (" + failAbove + ")");
        }
        return of(name, () -> {
            double value = supplier.getAsDouble();
            if (Double.isNaN(value)) {
                return CheckResult.fail(name, "no reading (NaN)");
            }
            String reading = format(value, unit);
            if (value > failAbove) {
                return CheckResult.fail(name, reading + " (above " + format(failAbove, unit) + ")");
            }
            if (value > warnAbove) {
                return CheckResult.warn(name, reading + " (above " + format(warnAbove, unit) + ")");
            }
            return CheckResult.pass(name, reading);
        });
    }

    /**
     * Range check (encoder at its zero, arm parked in its window):
     * {@code FAIL} outside {@code [min, max]}, {@code WARN} inside but
     * within {@code warnMargin} of an edge.
     */
    public static HealthCheck inRange(String name, DoubleSupplier supplier,
                                      double min, double max, double warnMargin,
                                      String unit) {
        Objects.requireNonNull(supplier, "supplier");
        if (!(min <= max)) {
            throw new IllegalArgumentException("min (" + min + ") must be <= max (" + max + ")");
        }
        if (!(warnMargin >= 0)) {
            throw new IllegalArgumentException("warnMargin must be >= 0, got " + warnMargin);
        }
        return of(name, () -> {
            double value = supplier.getAsDouble();
            if (Double.isNaN(value)) {
                return CheckResult.fail(name, "no reading (NaN)");
            }
            String reading = format(value, unit);
            String range = "[" + format(min, unit) + ", " + format(max, unit) + "]";
            if (value < min || value > max) {
                return CheckResult.fail(name, reading + " (outside " + range + ")");
            }
            if (value < min + warnMargin || value > max - warnMargin) {
                return CheckResult.warn(name, reading + " (near edge of " + range + ")");
            }
            return CheckResult.pass(name, reading);
        });
    }

    /** Range check with no warning margin. */
    public static HealthCheck inRange(String name, DoubleSupplier supplier,
                                      double min, double max, String unit) {
        return inRange(name, supplier, min, max, 0, unit);
    }

    /** {@link #atLeast} with no unit suffix on the reading. */
    public static HealthCheck atLeast(String name, DoubleSupplier supplier,
                                      double warnBelow, double failBelow) {
        return atLeast(name, supplier, warnBelow, failBelow, "");
    }

    /** {@link #atMost} with no unit suffix on the reading. */
    public static HealthCheck atMost(String name, DoubleSupplier supplier,
                                     double warnAbove, double failAbove) {
        return atMost(name, supplier, warnAbove, failAbove, "");
    }

    /** {@link #inRange} with no warning margin and no unit suffix. */
    public static HealthCheck inRange(String name, DoubleSupplier supplier,
                                      double min, double max) {
        return inRange(name, supplier, min, max, 0, "");
    }

    /** Battery voltage with the usual FTC thresholds: warn below 12 V, fail below 11 V. */
    public static HealthCheck batteryVoltage(DoubleSupplier supplier) {
        return batteryVoltage("battery", supplier,
                DEFAULT_BATTERY_WARN_VOLTS, DEFAULT_BATTERY_FAIL_VOLTS);
    }

    /** Battery voltage with team-chosen thresholds. */
    public static HealthCheck batteryVoltage(String name, DoubleSupplier supplier,
                                             double warnBelow, double failBelow) {
        return category(atLeast(name, supplier, warnBelow, failBelow, "V"), "power");
    }

    /** A check that always reports {@code SKIPPED} with a reason. */
    public static HealthCheck skipped(String name, String reason) {
        return of(name, () -> CheckResult.skipped(name, reason));
    }

    /** The same check, optional: its failure warns instead of benching. */
    public static HealthCheck optional(HealthCheck check) {
        return wrap(check, check.category(), false);
    }

    /** The same check under a different display category. */
    public static HealthCheck category(HealthCheck check, String category) {
        return wrap(check, category, check.required());
    }

    /** The same check with a description for the dashboard/telemetry. */
    public static HealthCheck described(HealthCheck check, final String description) {
        Objects.requireNonNull(check, "check");
        return new HealthCheck() {
            @Override public String name() { return check.name(); }
            @Override public CheckResult run() throws Exception { return check.run(); }
            @Override public String category() { return check.category(); }
            @Override public String description() {
                return description == null ? "" : description;
            }
            @Override public boolean required() { return check.required(); }
            @Override public boolean enabled() { return check.enabled(); }
        };
    }

    private static HealthCheck wrap(final HealthCheck check, final String category,
                                    final boolean required) {
        Objects.requireNonNull(check, "check");
        return new HealthCheck() {
            @Override public String name() { return check.name(); }
            @Override public CheckResult run() throws Exception { return check.run(); }
            @Override public String category() { return category; }
            @Override public String description() { return check.description(); }
            @Override public boolean required() { return required; }
            @Override public boolean enabled() { return check.enabled(); }
        };
    }

    static String format(double value, String unit) {
        String number = String.format(Locale.ROOT, "%.2f", value);
        return unit == null || unit.isEmpty() ? number : number + " " + unit;
    }

    private static final class SimpleCheck implements HealthCheck {
        private final String name;
        private final String category;
        private final boolean required;
        private final Callable<CheckResult> body;

        SimpleCheck(String name, String category, boolean required,
                    Callable<CheckResult> body) {
            this.name = Objects.requireNonNull(name, "name");
            if (name.trim().isEmpty()) {
                throw new IllegalArgumentException("check name must not be blank");
            }
            this.category = category == null || category.trim().isEmpty()
                    ? "general" : category;
            this.required = required;
            this.body = Objects.requireNonNull(body, "body");
        }

        @Override public String name() { return name; }
        @Override public CheckResult run() throws Exception { return body.call(); }
        @Override public String category() { return category; }
        @Override public boolean required() { return required; }
    }
}
