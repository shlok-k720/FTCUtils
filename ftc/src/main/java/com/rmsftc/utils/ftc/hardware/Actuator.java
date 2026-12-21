package com.rmsftc.utils.ftc.hardware;

import com.rmsftc.utils.control.PositionController;
import com.rmsftc.utils.control.VelocityController;
import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

import java.util.Objects;

/**
 * Anything that moves on command: a {@link MotorEx}, a {@link ServoEx},
 * or your own implementation. One interface for the three ways robot
 * code drives an actuator — power, velocity, position — so mechanisms
 * and drivetrains can hold an {@code Actuator} without caring which
 * kind it is.
 *
 * <p><b>Units.</b> The {@code double} methods use the actuator's own
 * units, declared by {@link #getPositionUnit()} /
 * {@link #getVelocityUnit()}: encoder ticks and ticks/sec for a motor,
 * 0..1 fraction for a standard servo, sensor units for a continuous
 * servo with a position sensor, open-loop power for one without. The
 * typed overloads take a {@link NumericalValue} in any
 * {@link PositionUnit} / {@link VelocityUnit} (degrees, radians,
 * revolutions, ticks, RPM, ...) and convert into the actuator's units,
 * so {@code lift.setPosition(PositionUnit.DEGREE.of(90))} and
 * {@code shooter.setVelocity(VelocityUnit.RPM.of(3000))} mean the same
 * thing on every actuator. A conversion that cannot mean anything —
 * RPM into a sensorless continuous servo's power, degrees into a motor
 * whose ticks-per-rev is unknown — throws instead of silently scaling
 * into nonsense.
 *
 * <p>The set* methods only store a target and select the matching
 * mode; nothing moves until {@link #update(double)} once per loop,
 * which runs the mode's controller (for velocity/position), the
 * limiter, and the write cache.
 *
 * <pre>
 * Actuator lift = new MotorEx(hardwareMap.get(DcMotorEx.class, "lift"));
 * lift.setPosition(1200);        // ticks (the motor's own unit)
 * lift.setPosition(PositionUnit.REVOLUTION.of(2));  // same idea, typed
 * // in the loop:
 * lift.update(dtSeconds);
 * if (lift.atTarget(10)) { ... }
 * </pre>
 *
 * <p>Not every actuator supports every mode equally: a standard servo
 * has no power or velocity mode (both {@code setPower} and
 * {@code setVelocity} throw {@link UnsupportedOperationException}; use
 * {@code setPosition}), and a continuous servo needs an external
 * position sensor for closed-loop position/velocity (without one,
 * {@code setVelocity} is open-loop power). Unsupported operations
 * throw rather than silently doing nothing.
 */
public interface Actuator {

    // ---- Power ----
    /** Sets wanted power (-1..1) and enters power mode. Applied on {@link #update}. */
    void setPower(double power);

    /** Power the hardware itself reports. */
    double getPower();

    /** Last power asked for via {@link #setPower}. */
    double getTargetPower();

    /** Last power actually written, or NaN if none yet. */
    double getAppliedPower();

    // ---- Velocity ----
    /** Sets wanted velocity (actuator units/sec) and enters velocity mode. */
    void setVelocity(double velocity);

    /** Measured velocity, actuator units/sec. */
    double getVelocity();

    /** Last velocity asked for via {@link #setVelocity}. */
    double getTargetVelocity();

    /** Unit of the {@code double} velocity methods. */
    default VelocityUnit getVelocityUnit() { return VelocityUnit.RAW_PER_SECOND; }

    /** {@link #setVelocity(double)} in a typed unit, converted to this actuator's. */
    default void setVelocity(NumericalValue<VelocityUnit> velocity) {
        Objects.requireNonNull(velocity, "velocity");
        setVelocity(velocity.convertTo(getVelocityUnit()).getValue());
    }

    /** Measured velocity as a typed value in {@link #getVelocityUnit()}. */
    default NumericalValue<VelocityUnit> getVelocityValue() {
        return getVelocityUnit().of(getVelocity());
    }

    /** Target velocity as a typed value in {@link #getVelocityUnit()}. */
    default NumericalValue<VelocityUnit> getTargetVelocityValue() {
        return getVelocityUnit().of(getTargetVelocity());
    }

    // ---- Position ----
    /**
     * Sets wanted position (actuator units: motor ticks, servo 0..1) and
     * enters position mode: each {@link #update} evaluates the position
     * controller at the target against the measured position. Targets
     * are clamped to {@link #setPositionLimits} when set.
     */
    void setPosition(double position);

    /** Measured position, actuator units. */
    double getPosition();

    /**
     * Last position asked for via {@link #setPosition}, <em>after</em>
     * clamping to the position limits — the target the controller is
     * actually driving to, so {@link #atTarget} can become true even
     * when the request was out of range.
     */
    double getTargetPosition();

    /** Unit of the {@code double} position methods. */
    default PositionUnit getPositionUnit() { return PositionUnit.RAW; }

    /** {@link #setPosition(double)} in a typed unit, converted to this actuator's. */
    default void setPosition(NumericalValue<PositionUnit> position) {
        Objects.requireNonNull(position, "position");
        setPosition(position.convertTo(getPositionUnit()).getValue());
    }

    /** Measured position as a typed value in {@link #getPositionUnit()}. */
    default NumericalValue<PositionUnit> getPositionValue() {
        return getPositionUnit().of(getPosition());
    }

    /** Clamped target position as a typed value in {@link #getPositionUnit()}. */
    default NumericalValue<PositionUnit> getTargetPositionValue() {
        return getPositionUnit().of(getTargetPosition());
    }

    /**
     * This actuator's own position controller. Configure it directly —
     * gains, gravity ({@code getPositionController().setGravityArm(...)}).
     * Claimed by this actuator; do not share between actuators
     * ({@code copy()} for the same gains).
     */
    PositionController getPositionController();

    /**
     * This actuator's own velocity controller. Configure it directly —
     * gains ({@code getVelocityController().kV.set(...)}).
     * Claimed by this actuator; do not share between actuators
     * ({@code copy()} for the same gains).
     */
    VelocityController getVelocityController();

    /** Which way positive commands point. */
    void setDirection(Direction direction);

    Direction getDirection();

    /**
     * Clamps position targets to [{@code min}, {@code max}] (actuator
     * units). Pass infinities (the default) for no limits.
     */
    void setPositionLimits(double min, double max);

    /** {@link #setPositionLimits(double, double)} in typed units. */
    default void setPositionLimits(NumericalValue<PositionUnit> min,
                                   NumericalValue<PositionUnit> max) {
        Objects.requireNonNull(min, "min");
        Objects.requireNonNull(max, "max");
        setPositionLimits(min.convertTo(getPositionUnit()).getValue(),
                max.convertTo(getPositionUnit()).getValue());
    }

    double getPositionLimitMin();

    double getPositionLimitMax();

    /**
     * Whether measured position is within {@code tolerance} (actuator
     * units) of the <em>clamped</em> target.
     */
    default boolean atTarget(double tolerance) {
        return Math.abs(getTargetPosition() - getPosition()) <= tolerance;
    }

    /** {@link #atTarget(double)} with a typed tolerance. */
    default boolean atTarget(NumericalValue<PositionUnit> tolerance) {
        Objects.requireNonNull(tolerance, "tolerance");
        return atTarget(Math.abs(tolerance.convertTo(getPositionUnit()).getValue()));
    }

    /** Position error: clamped target minus measured. */
    default double getPositionError() {
        return getTargetPosition() - getPosition();
    }

    // ---- Loop ----
    /**
     * Computes the active mode's output, limits it, writes if changed.
     * Call once per loop with dt in seconds.
     *
     * @return whether a write was sent to the hardware
     */
    boolean update(double dtSeconds);

    /**
     * Ramps to a stop over following updates: power/velocity targets go
     * to zero and the position target becomes the current position, so
     * a position loop holds where it is instead of driving on. A
     * standard servo holds its current commanded position.
     */
    void stop();

    /**
     * Stops now: zero power written immediately (a standard servo
     * re-writes its current position — holding, not snapping to zero),
     * controllers/limiter reset, targets as in {@link #stop()}.
     */
    void stopNow();

    /** Resets mode/targets/controllers/cache without writing. */
    void reset();

    /** Active mode name, e.g. {@code "POWER"}, {@code "VELOCITY"}, {@code "POSITION"}. */
    String getModeName();
}
