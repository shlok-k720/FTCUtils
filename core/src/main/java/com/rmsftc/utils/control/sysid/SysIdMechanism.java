package com.rmsftc.utils.control.sysid;

import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

/**
 * The thing being characterized: something SysId can drive with raw
 * power and read position/velocity from, in its own units (encoder
 * ticks and ticks/sec for a motor). In the ftc module,
 * {@code ActuatorSysIdMechanism} adapts any {@code Actuator};
 * {@link SimulatedMotor} is a simulated plant with known gains for
 * testing and practice.
 *
 * <p>The runner's loop is: check safety, {@link #setPower}, then
 * {@link #update(double)} once with the loop dt, then sample
 * position/velocity. For a real actuator {@code update} writes the
 * power to hardware; for a simulation it advances the physics.
 */
public interface SysIdMechanism {

    /** Commands raw power (-1..1). Applied on {@link #update}. */
    void setPower(double power);

    /** Measured position, in {@link #getPositionUnit()} units. */
    double getPosition();

    /** Measured velocity, in {@link #getVelocityUnit()} units per second. */
    double getVelocity();

    /** Applies the commanded power / advances the simulation by {@code dtSeconds}. */
    default void update(double dtSeconds) {}

    /** Stops now (zero power, written immediately where that applies). */
    default void stopNow() {
        setPower(0.0);
        update(0.0);
    }

    /** Unit of {@link #getPosition()}. */
    default PositionUnit getPositionUnit() { return PositionUnit.RAW; }

    /** Unit of {@link #getVelocity()}. */
    default VelocityUnit getVelocityUnit() { return VelocityUnit.RAW_PER_SECOND; }
}
