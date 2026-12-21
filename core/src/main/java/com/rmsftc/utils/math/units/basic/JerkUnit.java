package com.rmsftc.utils.math.units.basic;

import com.rmsftc.utils.math.units.NumericalUnit;
import com.rmsftc.utils.math.units.NumericalValue;

import java.util.Objects;

/**
 * A unit of jerk: how fast acceleration changes, e.g. ticks/sec&sup3;.
 * Jerk limits are what make an S-curve motion profile smooth instead
 * of snapping acceleration on and off. The base unit is one
 * <em>revolution per second cubed</em>; each unit's factor is how many
 * of it make one rev/sec&sup3;, per {@link NumericalUnit}. An
 * acceleration unit's {@link AccelerationUnit#perSecond()} is the
 * matching jerk unit.
 *
 * <pre>
 * NumericalValue&lt;JerkUnit&gt; j = JerkUnit.ticksPerSecondCubed(560).of(56000);
 * double revPerSec3 = j.convertTo(
 *         JerkUnit.REVOLUTIONS_PER_SECOND_CUBED).getValue(); // 100
 * </pre>
 */
public final class JerkUnit implements NumericalUnit<JerkUnit> {
    /** Revolutions per second cubed (the base unit). */
    public static final JerkUnit REVOLUTIONS_PER_SECOND_CUBED =
            new JerkUnit("rev/s^3", 1.0);
    /** Radians per second cubed. */
    public static final JerkUnit RADIANS_PER_SECOND_CUBED =
            new JerkUnit("rad/s^3", 2.0 * Math.PI);
    /** Degrees per second cubed. */
    public static final JerkUnit DEGREES_PER_SECOND_CUBED =
            new JerkUnit("deg/s^3", 360.0);
    /** An undeclared sensor unit per second cubed; see {@link PositionUnit#RAW}. */
    public static final JerkUnit RAW_PER_SECOND_CUBED =
            new JerkUnit("raw/s^3", 1.0);

    private final String name;
    private final double factor;

    private JerkUnit(String name, double factor) {
        this.name = name;
        this.factor = factor;
    }

    /** Encoder ticks per second cubed, given ticks per output-shaft revolution. */
    public static JerkUnit ticksPerSecondCubed(double ticksPerRev) {
        requirePositiveFinite(ticksPerRev, "ticksPerRev");
        return new JerkUnit("tick/s^3", ticksPerRev);
    }

    /** A named jerk unit with {@code perRevPerSecondCubed} units per rev/sec&sup3;. */
    public static JerkUnit of(String name, double perRevPerSecondCubed) {
        Objects.requireNonNull(name, "name");
        requirePositiveFinite(perRevPerSecondCubed, "perRevPerSecondCubed");
        return new JerkUnit(name, perRevPerSecondCubed);
    }

    private static void requirePositiveFinite(double value, String what) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(
                    what + " must be positive and finite: " + value);
        }
    }

    /** Display name, e.g. {@code "tick/s^3"}. */
    public String getName() { return name; }

    /** How many of this unit make one revolution per second cubed. */
    public double perRevPerSecondCubed() { return factor; }

    /** The acceleration unit this is the rate of change of (same scale, per second). */
    public AccelerationUnit accelerationUnit() {
        return AccelerationUnit.of(name.endsWith("/s^3")
                ? name.substring(0, name.length() - 4) + "/s^2" : name, factor);
    }

    @Override public NumericalValue<JerkUnit> baseFactor() {
        return NumericalValue.of(factor, this);
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof JerkUnit)) return false;
        JerkUnit other = (JerkUnit) o;
        return name.equals(other.name) && Double.compare(factor, other.factor) == 0;
    }

    @Override public int hashCode() { return Objects.hash(name, factor); }

    @Override public String toString() { return name; }
}
