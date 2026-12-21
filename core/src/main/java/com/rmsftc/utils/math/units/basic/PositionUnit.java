package com.rmsftc.utils.math.units.basic;

import com.rmsftc.utils.math.units.NumericalUnit;
import com.rmsftc.utils.math.units.NumericalValue;

import java.util.Objects;

/**
 * A unit of actuator position: encoder ticks, degrees, radians,
 * revolutions, a standard servo's 0..1 fraction, or a raw sensor unit.
 * The base unit is one <em>revolution</em>; each unit's factor is how
 * many of it make one revolution (360 degrees, 2&pi; radians,
 * {@code ticksPerRev} ticks, ...), per {@link NumericalUnit}.
 *
 * <p>Units whose size depends on the hardware are factories, not
 * constants: {@link #ticks(double)} needs the encoder's ticks per
 * revolution, {@link #servoFraction(double)} the servo's travel in
 * revolutions (0.5 for a 180&deg; servo). Two units with the same name
 * and factor are equal, so {@code ticks(560).equals(ticks(560))}.
 *
 * <p>Conversion is scale-only: it cannot express an offset. A standard
 * servo whose 0..1 fraction starts at a non-zero angle (see
 * {@code ServoEx.setAngleRange}) therefore handles the offset itself;
 * {@code servoFraction} alone says 0 fraction = 0 revolutions.
 *
 * <pre>
 * NumericalValue&lt;PositionUnit&gt; quarter = PositionUnit.DEGREE.of(90);
 * double ticks = quarter.convertTo(PositionUnit.ticks(560)).getValue(); // 140
 * </pre>
 */
public final class PositionUnit implements NumericalUnit<PositionUnit> {
    /** One output-shaft revolution (the base unit). */
    public static final PositionUnit REVOLUTION = new PositionUnit("revolution", 1.0);
    /** Radians of output-shaft rotation. */
    public static final PositionUnit RADIAN = new PositionUnit("radian", 2.0 * Math.PI);
    /** Degrees of output-shaft rotation. */
    public static final PositionUnit DEGREE = new PositionUnit("degree", 360.0);
    /**
     * An undeclared sensor unit. Factor 1 (one raw unit = one
     * revolution) is a placeholder, not a claim: converting a raw value
     * to degrees/ticks is only meaningful once the sensor's real unit
     * is declared (e.g. {@code ServoEx.setPositionSensor(sensor, unit)}).
     */
    public static final PositionUnit RAW = new PositionUnit("raw", 1.0);

    private final String name;
    private final double factor;

    private PositionUnit(String name, double factor) {
        this.name = name;
        this.factor = factor;
    }

    /** Encoder ticks, given the encoder's ticks per output-shaft revolution. */
    public static PositionUnit ticks(double ticksPerRev) {
        requirePositiveFinite(ticksPerRev, "ticksPerRev");
        return new PositionUnit("tick", ticksPerRev);
    }

    /**
     * A standard servo's 0..1 fraction, given its full travel in
     * revolutions (0.5 for 180&deg;, 0.75 for 270&deg;).
     */
    public static PositionUnit servoFraction(double travelRevolutions) {
        requirePositiveFinite(travelRevolutions, "travelRevolutions");
        return new PositionUnit("servoFraction", 1.0 / travelRevolutions);
    }

    /** A named position unit with {@code perRevolution} units per revolution. */
    public static PositionUnit of(String name, double perRevolution) {
        Objects.requireNonNull(name, "name");
        requirePositiveFinite(perRevolution, "perRevolution");
        return new PositionUnit(name, perRevolution);
    }

    private static void requirePositiveFinite(double value, String what) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(what + " must be positive and finite: " + value);
        }
    }

    /** Display name, e.g. {@code "tick"}, {@code "degree"}. */
    public String getName() { return name; }

    /** How many of this unit make one revolution. */
    public double perRevolution() { return factor; }

    /** The matching velocity unit: this position unit per second. */
    public VelocityUnit perSecond() {
        return VelocityUnit.of(name + "/s", factor);
    }

    /**
     * This position unit divided by a time unit, as a velocity unit:
     * {@code REVOLUTION.per(TimeUnit.MINUTE)} is RPM,
     * {@code DEGREE.per(TimeUnit.SECOND)} is degrees per second.
     */
    public VelocityUnit per(TimeUnit time) {
        java.util.Objects.requireNonNull(time, "time");
        return VelocityUnit.of(name + "/" + time.name().toLowerCase(),
                factor / time.baseFactor().getValue());
    }

    @Override public NumericalValue<PositionUnit> baseFactor() {
        return NumericalValue.of(factor, this);
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PositionUnit)) return false;
        PositionUnit other = (PositionUnit) o;
        return name.equals(other.name) && Double.compare(factor, other.factor) == 0;
    }

    @Override public int hashCode() { return Objects.hash(name, factor); }

    @Override public String toString() { return name; }
}
