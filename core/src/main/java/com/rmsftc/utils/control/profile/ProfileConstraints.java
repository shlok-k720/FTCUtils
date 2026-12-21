package com.rmsftc.utils.control.profile;

import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.AccelerationUnit;
import com.rmsftc.utils.math.units.basic.JerkUnit;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

import java.util.Objects;

/**
 * The limits a motion profile must respect: maximum velocity,
 * maximum acceleration, and (for S-curve profiles) maximum jerk —
 * jerk is how fast acceleration itself may change, so a jerk limit is
 * what rounds the corners off acceleration instead of snapping it on.
 *
 * <p>All three limits are stated in one position unit's family: if the
 * position unit is encoder ticks, velocity is ticks/sec, acceleration
 * ticks/sec&sup2;, jerk ticks/sec&sup3;. The typed constructor takes
 * {@link NumericalValue}s in any matching units (RPM, RPM/sec, ...)
 * and converts them into that family, so the numbers a profile plans
 * with always match the actuator's own units.
 *
 * <pre>
 * // Plain doubles, in the actuator's own units (ticks here):
 * ProfileConstraints limits = ProfileConstraints.of(2000, 8000, 60000);
 *
 * // Typed, converted for you (position unit = ticks of a 560-tick motor):
 * ProfileConstraints typed = new ProfileConstraints(
 *         PositionUnit.ticks(560),
 *         VelocityUnit.RPM.of(200),
 *         AccelerationUnit.RPM_PER_SECOND.of(800),
 *         JerkUnit.ticksPerSecondCubed(560).of(60000));
 *
 * // Kotlin:
 * // val limits = ProfileConstraints.of(2000.0, 8000.0, 60000.0)
 * </pre>
 *
 * <p>Trapezoid profiles ignore the jerk limit (acceleration steps
 * instantly); pass {@link Double#POSITIVE_INFINITY} jerk, or use the
 * two-argument {@link #of(double, double)}, when only a trapezoid is
 * planned. An S-curve profile requires a finite jerk limit.
 */
public final class ProfileConstraints {
    private final PositionUnit positionUnit;
    private final double maxVelocity;
    private final double maxAcceleration;
    private final double maxJerk;

    /**
     * Limits in raw doubles of {@code positionUnit}'s family
     * (positionUnit/sec, /sec&sup2;, /sec&sup3;). {@code maxJerk} may
     * be {@link Double#POSITIVE_INFINITY} (trapezoid only).
     */
    public ProfileConstraints(PositionUnit positionUnit, double maxVelocity,
                              double maxAcceleration, double maxJerk) {
        this.positionUnit = Objects.requireNonNull(positionUnit, "positionUnit");
        this.maxVelocity = requirePositiveFinite(maxVelocity, "maxVelocity");
        this.maxAcceleration = requirePositiveFinite(maxAcceleration, "maxAcceleration");
        if (Double.isNaN(maxJerk) || maxJerk <= 0.0) {
            throw new IllegalArgumentException(
                    "maxJerk must be positive (or +infinity for trapezoid-only): " + maxJerk);
        }
        this.maxJerk = maxJerk;
    }

    /** Typed limits, converted into {@code positionUnit}'s family. */
    public ProfileConstraints(PositionUnit positionUnit,
                              NumericalValue<VelocityUnit> maxVelocity,
                              NumericalValue<AccelerationUnit> maxAcceleration,
                              NumericalValue<JerkUnit> maxJerk) {
        this(positionUnit,
                convertVelocity(positionUnit, maxVelocity),
                convertAcceleration(positionUnit, maxAcceleration),
                convertJerk(positionUnit, maxJerk));
    }

    /** Trapezoid limits in raw actuator units (no jerk limit). */
    public static ProfileConstraints of(double maxVelocity, double maxAcceleration) {
        return new ProfileConstraints(PositionUnit.RAW, maxVelocity, maxAcceleration,
                Double.POSITIVE_INFINITY);
    }

    /** S-curve limits in raw actuator units. */
    public static ProfileConstraints of(double maxVelocity, double maxAcceleration,
                                        double maxJerk) {
        return new ProfileConstraints(PositionUnit.RAW, maxVelocity, maxAcceleration, maxJerk);
    }

    /** Typed trapezoid limits (no jerk limit), converted to {@code positionUnit}. */
    public static ProfileConstraints of(PositionUnit positionUnit,
                                        NumericalValue<VelocityUnit> maxVelocity,
                                        NumericalValue<AccelerationUnit> maxAcceleration) {
        return new ProfileConstraints(positionUnit, maxVelocity, maxAcceleration, null);
    }

    public static Builder builder(PositionUnit positionUnit) {
        return new Builder(positionUnit);
    }

    private static double convertVelocity(PositionUnit unit,
                                          NumericalValue<VelocityUnit> value) {
        Objects.requireNonNull(value, "maxVelocity");
        return value.convertTo(unit.perSecond()).getValue();
    }

    private static double convertAcceleration(PositionUnit unit,
                                              NumericalValue<AccelerationUnit> value) {
        Objects.requireNonNull(value, "maxAcceleration");
        return value.convertTo(unit.perSecond().perSecond()).getValue();
    }

    private static double convertJerk(PositionUnit unit, NumericalValue<JerkUnit> value) {
        if (value == null) return Double.POSITIVE_INFINITY;
        return value.convertTo(unit.perSecond().perSecond().perSecond()).getValue();
    }

    private static double requirePositiveFinite(double value, String what) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(
                    what + " must be positive and finite: " + value);
        }
        return value;
    }

    public PositionUnit getPositionUnit() { return positionUnit; }

    /** Maximum velocity, in position units per second. */
    public double getMaxVelocity() { return maxVelocity; }

    /** Maximum acceleration, in position units per second squared. */
    public double getMaxAcceleration() { return maxAcceleration; }

    /** Maximum jerk, in position units per second cubed; may be +infinity. */
    public double getMaxJerk() { return maxJerk; }

    public NumericalValue<VelocityUnit> maxVelocityValue() {
        return positionUnit.perSecond().of(maxVelocity);
    }

    public NumericalValue<AccelerationUnit> maxAccelerationValue() {
        return positionUnit.perSecond().perSecond().of(maxAcceleration);
    }

    /** Typed jerk limit; empty-handed (+infinity) still returns a value. */
    public NumericalValue<JerkUnit> maxJerkValue() {
        return positionUnit.perSecond().perSecond().perSecond().of(maxJerk);
    }

    /** Same limits with a different jerk cap (e.g. adding one for an S-curve). */
    public ProfileConstraints withMaxJerk(double newMaxJerk) {
        return new ProfileConstraints(positionUnit, maxVelocity, maxAcceleration, newMaxJerk);
    }

    public ProfileConstraints withMaxVelocity(double newMaxVelocity) {
        return new ProfileConstraints(positionUnit, newMaxVelocity, maxAcceleration, maxJerk);
    }

    public ProfileConstraints withMaxAcceleration(double newMaxAcceleration) {
        return new ProfileConstraints(positionUnit, maxVelocity, newMaxAcceleration, maxJerk);
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ProfileConstraints)) return false;
        ProfileConstraints other = (ProfileConstraints) o;
        return positionUnit.equals(other.positionUnit)
                && Double.compare(maxVelocity, other.maxVelocity) == 0
                && Double.compare(maxAcceleration, other.maxAcceleration) == 0
                && Double.compare(maxJerk, other.maxJerk) == 0;
    }

    @Override public int hashCode() {
        int h = positionUnit.hashCode();
        h = 31 * h + Double.hashCode(maxVelocity);
        h = 31 * h + Double.hashCode(maxAcceleration);
        return 31 * h + Double.hashCode(maxJerk);
    }

    @Override public String toString() {
        return "ProfileConstraints{" + positionUnit + ", maxVelocity=" + maxVelocity
                + ", maxAcceleration=" + maxAcceleration + ", maxJerk=" + maxJerk + "}";
    }

    /** Builder for {@link ProfileConstraints}; unset jerk means trapezoid-only. */
    public static final class Builder {
        private final PositionUnit positionUnit;
        private double maxVelocity;
        private double maxAcceleration;
        private double maxJerk = Double.POSITIVE_INFINITY;

        private Builder(PositionUnit positionUnit) {
            this.positionUnit = Objects.requireNonNull(positionUnit, "positionUnit");
        }

        public Builder maxVelocity(double value) { this.maxVelocity = value; return this; }

        public Builder maxVelocity(NumericalValue<VelocityUnit> value) {
            this.maxVelocity = convertVelocity(positionUnit, value); return this;
        }

        public Builder maxAcceleration(double value) {
            this.maxAcceleration = value; return this;
        }

        public Builder maxAcceleration(NumericalValue<AccelerationUnit> value) {
            this.maxAcceleration = convertAcceleration(positionUnit, value); return this;
        }

        public Builder maxJerk(double value) { this.maxJerk = value; return this; }

        public Builder maxJerk(NumericalValue<JerkUnit> value) {
            this.maxJerk = convertJerk(positionUnit, value); return this;
        }

        public ProfileConstraints build() {
            return new ProfileConstraints(positionUnit, maxVelocity, maxAcceleration, maxJerk);
        }
    }
}
