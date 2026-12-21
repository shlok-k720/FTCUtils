package com.rmsftc.utils.math.units.basic;

import com.rmsftc.utils.math.units.NumericalUnit;
import com.rmsftc.utils.math.units.NumericalValue;

import java.util.Objects;

/**
 * A unit of actuator velocity: ticks/sec, RPM, radians/sec, degrees/sec,
 * revolutions/sec, or a raw sensor unit per second. The base unit is
 * one <em>revolution per second</em>; each unit's factor is how many of
 * it make one revolution per second (60 RPM, 2&pi; rad/s,
 * {@code ticksPerRev} ticks/sec, ...), per {@link NumericalUnit}.
 * The velocity counterpart of {@link PositionUnit}; a position unit's
 * {@link PositionUnit#perSecond()} is the matching velocity unit.
 *
 * <pre>
 * NumericalValue&lt;VelocityUnit&gt; spin = VelocityUnit.RPM.of(3000);
 * double tps = spin.convertTo(VelocityUnit.ticksPerSecond(560)).getValue(); // 28000
 * </pre>
 */
public final class VelocityUnit implements NumericalUnit<VelocityUnit> {
    /** Revolutions per second (the base unit). */
    public static final VelocityUnit REVOLUTIONS_PER_SECOND =
            new VelocityUnit("rev/s", 1.0);
    /** Revolutions per minute. */
    public static final VelocityUnit RPM = new VelocityUnit("rpm", 60.0);
    /** Radians per second. */
    public static final VelocityUnit RADIANS_PER_SECOND =
            new VelocityUnit("rad/s", 2.0 * Math.PI);
    /** Degrees per second. */
    public static final VelocityUnit DEGREES_PER_SECOND =
            new VelocityUnit("deg/s", 360.0);
    /**
     * An undeclared sensor unit per second; see {@link PositionUnit#RAW}
     * for why converting it elsewhere is meaningless until declared.
     */
    public static final VelocityUnit RAW_PER_SECOND = new VelocityUnit("raw/s", 1.0);
    /**
     * Open-loop power (-1..1), what a continuous servo without a sensor
     * is actually commanded in. Not a velocity: typed velocity calls on
     * such a servo accept only this unit and reject conversions from
     * real velocity units rather than scaling them into nonsense.
     */
    public static final VelocityUnit POWER = new VelocityUnit("power", 1.0);

    private final String name;
    private final double factor;

    private VelocityUnit(String name, double factor) {
        this.name = name;
        this.factor = factor;
    }

    /** Encoder ticks per second, given ticks per output-shaft revolution. */
    public static VelocityUnit ticksPerSecond(double ticksPerRev) {
        if (!Double.isFinite(ticksPerRev) || ticksPerRev <= 0.0) {
            throw new IllegalArgumentException(
                    "ticksPerRev must be positive and finite: " + ticksPerRev);
        }
        return new VelocityUnit("tick/s", ticksPerRev);
    }

    /** A named velocity unit with {@code perRevPerSecond} units per rev/sec. */
    public static VelocityUnit of(String name, double perRevPerSecond) {
        Objects.requireNonNull(name, "name");
        if (!Double.isFinite(perRevPerSecond) || perRevPerSecond <= 0.0) {
            throw new IllegalArgumentException(
                    "perRevPerSecond must be positive and finite: " + perRevPerSecond);
        }
        return new VelocityUnit(name, perRevPerSecond);
    }

    /**
     * This velocity unit times a time unit, as a position unit:
     * velocity times time is position, e.g.
     * {@code DEGREES_PER_SECOND.times(TimeUnit.SECOND)} converts like
     * {@link PositionUnit#DEGREE}.
     */
    public PositionUnit times(TimeUnit time) {
        java.util.Objects.requireNonNull(time, "time");
        return PositionUnit.of(name + "*" + time.name().toLowerCase(),
                factor * time.baseFactor().getValue());
    }

    /** The matching acceleration unit: this velocity unit per second. */
    public AccelerationUnit perSecond() {
        return AccelerationUnit.of(name.endsWith("/s")
                ? name.substring(0, name.length() - 2) + "/s^2" : name + "/s^2", factor);
    }

    /** This velocity unit divided by a time unit, as an acceleration unit. */
    public AccelerationUnit per(TimeUnit time) {
        Objects.requireNonNull(time, "time");
        return AccelerationUnit.of(name + "/" + time.name().toLowerCase(),
                factor / time.baseFactor().getValue());
    }

    /** The position unit this is the rate of change of (same scale). */
    public PositionUnit positionUnit() {
        return PositionUnit.of(name.replace("/s", ""), factor);
    }

    /** Display name, e.g. {@code "tick/s"}, {@code "rpm"}. */
    public String getName() { return name; }

    /** How many of this unit make one revolution per second. */
    public double perRevPerSecond() { return factor; }

    @Override public NumericalValue<VelocityUnit> baseFactor() {
        return NumericalValue.of(factor, this);
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VelocityUnit)) return false;
        VelocityUnit other = (VelocityUnit) o;
        return name.equals(other.name) && Double.compare(factor, other.factor) == 0;
    }

    @Override public int hashCode() { return Objects.hash(name, factor); }

    @Override public String toString() { return name; }
}
