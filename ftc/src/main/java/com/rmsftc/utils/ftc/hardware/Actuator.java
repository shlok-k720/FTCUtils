package com.rmsftc.utils.ftc.hardware;

import com.rmsftc.utils.control.Controller;
import com.rmsftc.utils.control.PositionController;

import java.util.function.DoubleSupplier;

/**
 * Anything that moves on command: a {@link MotorEx}, a {@link ServoEx},
 * or your own implementation. One interface for the three ways robot
 * code drives an actuator — power, velocity, position — so mechanisms
 * and drivetrains can hold an {@code Actuator} without caring which
 * kind it is.
 *
 * <p>Units are the actuator's own: position is encoder ticks for a
 * motor, 0..1 for a standard servo; velocity is ticks/sec for a motor
 * and power-like (-1..1) for a continuous servo. The set* methods only
 * store a target and select the matching mode; nothing moves until
 * {@link #update(double)} once per loop, which runs the mode's
 * controller (for velocity/position), the limiter, and the write cache.
 *
 * <pre>
 * Actuator lift = new MotorEx(hardwareMap.get(DcMotorEx.class, "lift"));
 * lift.setPosition(1200);        // ticks
 * // in the loop:
 * lift.update(dtSeconds);
 * if (lift.atTarget(10)) { ... }
 * </pre>
 *
 * <p>Not every actuator supports every mode equally: a standard servo
 * has no velocity loop (its {@code setVelocity} is open-loop power) and
 * a continuous servo needs an external position sensor for closed-loop
 * position. Implementations document their own behaviour; unsupported
 * operations throw {@link UnsupportedOperationException} rather than
 * silently doing nothing.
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

    /** Last position asked for via {@link #setPosition} (before limit clamping). */
    double getTargetPosition();

    /** This actuator's own position controller. Do not share between actuators. */
    Controller getPositionController();

    /** Replaces the position controller with any {@link Controller}. */
    void setPositionController(Controller controller);

    /** Elevator gravity feedforward ({@code kG} constant) on the position controller. */
    default void setGravityConstant(double kG) { positionControllerOrThrow().setGravityConstant(kG); }

    /** Arm gravity feedforward {@code kG*cos(position*angleScale+angleOffset)}. */
    default void setGravityArm(double kG, double angleScale, double angleOffset) {
        positionControllerOrThrow().setGravityArm(kG, angleScale, angleOffset);
    }

    /** Arm gravity feedforward from an angle source (radians, 0 = horizontal). */
    default void setGravityArm(double kG, DoubleSupplier angleRadians) {
        positionControllerOrThrow().setGravityArm(kG, angleRadians);
    }

    default PositionController positionControllerOrThrow() {
        if (getPositionController() instanceof PositionController) {
            return (PositionController) getPositionController();
        }
        throw new UnsupportedOperationException(
                "gravity needs a PositionController; set one with setPositionController");
    }

    /**
     * Clamps position targets to [{@code min}, {@code max}] (actuator
     * units). Pass infinities (the default) for no limits.
     */
    void setPositionLimits(double min, double max);

    double getPositionLimitMin();

    double getPositionLimitMax();

    /** Whether measured position is within {@code tolerance} of the target. */
    default boolean atTarget(double tolerance) {
        return Math.abs(getTargetPosition() - getPosition()) <= tolerance;
    }

    /** Position error: target minus measured. */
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

    /** Ramps to a stop (zero target; applied over following updates). */
    void stop();

    /** Stops now: zero written immediately, controllers/limiter reset. */
    void stopNow();

    /** Resets mode/targets/controllers/cache without writing. */
    void reset();

    /** Active mode name, e.g. {@code "POWER"}, {@code "VELOCITY"}, {@code "POSITION"}. */
    String getModeName();
}
