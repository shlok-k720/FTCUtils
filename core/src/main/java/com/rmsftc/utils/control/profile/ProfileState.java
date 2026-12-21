package com.rmsftc.utils.control.profile;

import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.AccelerationUnit;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

/**
 * Where a motion profile is at one instant: position, velocity (how
 * fast position is changing), and acceleration (how fast velocity is
 * changing), all in the profile's own units — encoder ticks,
 * ticks/sec, and ticks/sec&sup2; for a motor, degrees and friends for
 * an arm. Immutable; a profile hands out a fresh state per query.
 *
 * <pre>
 * ProfileState now = profile.calculate(elapsedSeconds);
 * double ticks = now.position;
 * double ticksPerSecond = now.velocity;
 * </pre>
 */
public final class ProfileState {
    /** At rest at position zero. */
    public static final ProfileState ZERO = new ProfileState(0.0, 0.0, 0.0);

    public final double position;
    public final double velocity;
    public final double acceleration;

    public ProfileState(double position, double velocity, double acceleration) {
        if (!Double.isFinite(position) || !Double.isFinite(velocity)
                || !Double.isFinite(acceleration)) {
            throw new IllegalArgumentException("profile state must be finite: "
                    + position + ", " + velocity + ", " + acceleration);
        }
        this.position = position;
        this.velocity = velocity;
        this.acceleration = acceleration;
    }

    /** At rest at {@code position}. */
    public static ProfileState atRest(double position) {
        return new ProfileState(position, 0.0, 0.0);
    }

    public double getPosition() { return position; }
    public double getVelocity() { return velocity; }
    public double getAcceleration() { return acceleration; }

    /** Position as a typed value in {@code unit} (the profile's position unit). */
    public NumericalValue<PositionUnit> positionValue(PositionUnit unit) {
        return unit.of(position);
    }

    /** Velocity as a typed value in {@code unit} (the profile's velocity unit). */
    public NumericalValue<VelocityUnit> velocityValue(VelocityUnit unit) {
        return unit.of(velocity);
    }

    /** Acceleration as a typed value in {@code unit}. */
    public NumericalValue<AccelerationUnit> accelerationValue(AccelerationUnit unit) {
        return unit.of(acceleration);
    }

    public ProfileState withPosition(double newPosition) {
        return new ProfileState(newPosition, velocity, acceleration);
    }

    public ProfileState withVelocity(double newVelocity) {
        return new ProfileState(position, newVelocity, acceleration);
    }

    public ProfileState withAcceleration(double newAcceleration) {
        return new ProfileState(position, velocity, newAcceleration);
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ProfileState)) return false;
        ProfileState other = (ProfileState) o;
        return Double.compare(position, other.position) == 0
                && Double.compare(velocity, other.velocity) == 0
                && Double.compare(acceleration, other.acceleration) == 0;
    }

    @Override public int hashCode() {
        int h = Double.hashCode(position);
        h = 31 * h + Double.hashCode(velocity);
        return 31 * h + Double.hashCode(acceleration);
    }

    @Override public String toString() {
        return "ProfileState{position=" + position + ", velocity=" + velocity
                + ", acceleration=" + acceleration + "}";
    }
}
