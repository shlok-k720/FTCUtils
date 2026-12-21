package com.rmsftc.utils.math.units.basic;

import com.rmsftc.utils.math.units.NumericalUnit;
import com.rmsftc.utils.math.units.NumericalValue;

import java.util.Objects;

/**
 * A unit of actuator acceleration: how fast velocity changes, e.g.
 * ticks/sec&sup2;, RPM/sec, radians/sec&sup2;. The base unit is one
 * <em>revolution per second squared</em>; each unit's factor is how
 * many of it make one rev/sec&sup2; (60 RPM/sec, 2&pi; rad/sec&sup2;,
 * {@code ticksPerRev} ticks/sec&sup2;, ...), per {@link NumericalUnit}.
 * The acceleration counterpart of {@link VelocityUnit}; a velocity
 * unit's {@link VelocityUnit#perSecond()} is the matching acceleration
 * unit, and {@link #perSecond()} here gives the matching
 * {@link JerkUnit} (jerk is how fast acceleration changes).
 *
 * <pre>
 * NumericalValue&lt;AccelerationUnit&gt; a =
 *         AccelerationUnit.ticksPerSecondSquared(560).of(11200);
 * double revPerSec2 = a.convertTo(
 *         AccelerationUnit.REVOLUTIONS_PER_SECOND_SQUARED).getValue(); // 20
 * </pre>
 */
public final class AccelerationUnit implements NumericalUnit<AccelerationUnit> {
    /** Revolutions per second squared (the base unit). */
    public static final AccelerationUnit REVOLUTIONS_PER_SECOND_SQUARED =
            new AccelerationUnit("rev/s^2", 1.0);
    /** Revolutions per minute per second (RPM gained each second). */
    public static final AccelerationUnit RPM_PER_SECOND =
            new AccelerationUnit("rpm/s", 60.0);
    /** Radians per second squared. */
    public static final AccelerationUnit RADIANS_PER_SECOND_SQUARED =
            new AccelerationUnit("rad/s^2", 2.0 * Math.PI);
    /** Degrees per second squared. */
    public static final AccelerationUnit DEGREES_PER_SECOND_SQUARED =
            new AccelerationUnit("deg/s^2", 360.0);
    /** An undeclared sensor unit per second squared; see {@link PositionUnit#RAW}. */
    public static final AccelerationUnit RAW_PER_SECOND_SQUARED =
            new AccelerationUnit("raw/s^2", 1.0);

    private final String name;
    private final double factor;

    private AccelerationUnit(String name, double factor) {
        this.name = name;
        this.factor = factor;
    }

    /** Encoder ticks per second squared, given ticks per output-shaft revolution. */
    public static AccelerationUnit ticksPerSecondSquared(double ticksPerRev) {
        requirePositiveFinite(ticksPerRev, "ticksPerRev");
        return new AccelerationUnit("tick/s^2", ticksPerRev);
    }

    /** A named acceleration unit with {@code perRevPerSecondSquared} units per rev/sec&sup2;. */
    public static AccelerationUnit of(String name, double perRevPerSecondSquared) {
        Objects.requireNonNull(name, "name");
        requirePositiveFinite(perRevPerSecondSquared, "perRevPerSecondSquared");
        return new AccelerationUnit(name, perRevPerSecondSquared);
    }

    private static void requirePositiveFinite(double value, String what) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(
                    what + " must be positive and finite: " + value);
        }
    }

    /** Display name, e.g. {@code "tick/s^2"}, {@code "rpm/s"}. */
    public String getName() { return name; }

    /** How many of this unit make one revolution per second squared. */
    public double perRevPerSecondSquared() { return factor; }

    /** The matching jerk unit: this acceleration unit per second. */
    public JerkUnit perSecond() {
        return JerkUnit.of(name.endsWith("/s^2")
                ? name.substring(0, name.length() - 4) + "/s^3" : name + "/s^3", factor);
    }

    /** This acceleration unit divided by a time unit, as a jerk unit. */
    public JerkUnit per(TimeUnit time) {
        Objects.requireNonNull(time, "time");
        return JerkUnit.of(name + "/" + time.name().toLowerCase(),
                factor / time.baseFactor().getValue());
    }

    /** The velocity unit this is the rate of change of (same scale, per second). */
    public VelocityUnit velocityUnit() {
        return VelocityUnit.of(name.endsWith("/s^2")
                ? name.substring(0, name.length() - 4) + "/s" : name, factor);
    }

    @Override public NumericalValue<AccelerationUnit> baseFactor() {
        return NumericalValue.of(factor, this);
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AccelerationUnit)) return false;
        AccelerationUnit other = (AccelerationUnit) o;
        return name.equals(other.name) && Double.compare(factor, other.factor) == 0;
    }

    @Override public int hashCode() { return Objects.hash(name, factor); }

    @Override public String toString() { return name; }
}
