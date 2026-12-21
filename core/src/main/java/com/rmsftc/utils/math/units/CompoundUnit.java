package com.rmsftc.utils.math.units;

import java.util.Objects;

/**
 * A unit made by multiplying or dividing two units: degrees per second
 * ({@code AngleUnit.DEGREE.divide(TimeUnit.SECOND)}), revolutions per
 * minute, meters per second, or a velocity times a time
 * ({@code VelocityUnit.DEGREES_PER_SECOND.multiply(TimeUnit.SECOND)},
 * which is an angle again in compound form).
 *
 * <p>The factor follows {@link NumericalUnit}'s from-base convention:
 * for a product it is {@code f1 * f2}, for a quotient {@code f1 / f2}.
 * Example: one radian per second is 180/&pi; degrees per second, and
 * {@code DEGREE.divide(SECOND)} has factor {@code (180/&pi;) / 1}.
 * One revolution per minute: {@code REVOLUTION.divide(MINUTE)} has
 * factor {@code (1/2&pi;) / (1/60) = 60/2&pi;}, the number of rev/min
 * in one rad/s.
 *
 * <p>Compound units convert among themselves (deg/s to rev/min). They
 * do not convert to a plain unit kind: {@code (deg/s) * s} is a
 * {@code CompoundUnit}, not an {@code AngleUnit}. Where a typed result
 * exists, prefer it: {@code PositionUnit.per(TimeUnit)} gives a
 * {@code VelocityUnit} and {@code VelocityUnit.times(TimeUnit)} gives
 * a {@code PositionUnit}.
 */
public final class CompoundUnit implements NumericalUnit<CompoundUnit> {
    private final String name;
    private final double factor;

    private CompoundUnit(String name, double factor) {
        this.name = name;
        this.factor = factor;
    }

    /** {@code numerator / denominator}, e.g. angle divided by time. */
    public static CompoundUnit divide(NumericalUnit<?> numerator,
                                      NumericalUnit<?> denominator) {
        Objects.requireNonNull(numerator, "numerator");
        Objects.requireNonNull(denominator, "denominator");
        return new CompoundUnit(numerator + "/" + denominator,
                factorOf(numerator) / factorOf(denominator));
    }

    /** {@code first * second}, e.g. velocity times time. */
    public static CompoundUnit multiply(NumericalUnit<?> first,
                                        NumericalUnit<?> second) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        return new CompoundUnit(first + "*" + second,
                factorOf(first) * factorOf(second));
    }

    /** A named compound unit with an explicit from-base factor. */
    public static CompoundUnit of(String name, double factor) {
        Objects.requireNonNull(name, "name");
        if (!Double.isFinite(factor) || factor <= 0.0) {
            throw new IllegalArgumentException(
                    "factor must be positive and finite: " + factor);
        }
        return new CompoundUnit(name, factor);
    }

    private static double factorOf(NumericalUnit<?> unit) {
        return unit.baseFactor().getValue();
    }

    /** Display name, e.g. {@code "DEGREE/SECOND"}. */
    public String getName() { return name; }

    @Override public NumericalValue<CompoundUnit> baseFactor() {
        return NumericalValue.of(factor, this);
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CompoundUnit)) return false;
        CompoundUnit other = (CompoundUnit) o;
        return name.equals(other.name)
                && Double.compare(factor, other.factor) == 0;
    }

    @Override public int hashCode() { return Objects.hash(name, factor); }

    @Override public String toString() { return name; }
}
