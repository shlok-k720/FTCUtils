package com.rmsftc.utils.ftc.hardware;

import com.rmsftc.utils.config.Configurator;
import com.rmsftc.utils.control.profile.ProfileConstraints;
import com.rmsftc.utils.control.profile.ProfileState;
import com.rmsftc.utils.control.profile.ProfileType;
import com.rmsftc.utils.control.profile.ProfiledPositionController;
import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.PositionUnit;

import java.util.Objects;

/**
 * Drives an {@link Actuator} along a motion profile to a goal
 * position: the ftc-side wrapper around core's
 * {@link ProfiledPositionController}. Each {@link #update(double)}
 * computes the profile-tracking power and applies it through the
 * actuator's power mode (so its limiter and write cache still
 * apply).
 *
 * <pre>
 * ProfiledActuatorController lift = new ProfiledActuatorController(
 *         liftMotor, ProfileConstraints.of(2000, 8000, 60000), ProfileType.S_CURVE,
 *         c -&gt; { c.kS.set(0.05); c.kV.set(1.0 / 2800); });
 * liftMotor.getPositionController().p.set(0.002);
 * lift.setGoal(3000);            // ticks
 * // in the loop:
 * lift.update(dtSeconds);
 * if (lift.atGoal(10)) { ... }
 * </pre>
 *
 * <p>Kotlin:
 * <pre>
 * val lift = ProfiledActuatorController(
 *     liftMotor, ProfileConstraints.of(2000.0, 8000.0, 60000.0),
 *     ProfileType.S_CURVE) { it.kS.set(0.05); it.kV.set(1.0 / 2800) }
 * lift.setGoal(3000.0)
 * </pre>
 *
 * <p>The feedback controller is the actuator's own
 * {@link Actuator#getPositionController()}, so gains and gravity
 * configured there are what runs. Goals are clamped to the
 * actuator's position limits. {@link #setGoal(double)} plans from
 * the actuator's measured position/velocity when no move is in
 * flight, and replans smoothly from the profile state mid-move.
 */
public class ProfiledActuatorController {
    private final Actuator actuator;
    private final ProfiledPositionController controller;

    public ProfiledActuatorController(Actuator actuator, ProfileConstraints constraints,
                                      ProfileType type) {
        this(actuator, constraints, type, config -> {});
    }

    public ProfiledActuatorController(Actuator actuator, ProfileConstraints constraints,
                                      ProfileType type,
                                      Configurator<ProfiledPositionController> configurator) {
        this.actuator = Objects.requireNonNull(actuator, "actuator");
        this.controller = new ProfiledPositionController(constraints, type,
                actuator.getPositionController(), configurator);
    }

    public Actuator getActuator() { return actuator; }

    /** The core controller doing the math (feedforward gains live here). */
    public ProfiledPositionController getController() { return controller; }

    /**
     * Starts (or retargets) a move to {@code goalPosition} in the
     * actuator's units, clamped to its position limits.
     */
    public void setGoal(double goalPosition) {
        double clamped = clampToLimits(goalPosition);
        if (controller.hasGoal() && !controller.isProfileFinished()) {
            controller.setGoal(clamped);
        } else {
            controller.setGoal(clamped, actuator.getPosition(), actuator.getVelocity());
        }
    }

    /** {@link #setGoal(double)} with a typed goal, converted to the actuator's unit. */
    public void setGoal(NumericalValue<PositionUnit> goal) {
        Objects.requireNonNull(goal, "goal");
        setGoal(goal.convertTo(actuator.getPositionUnit()).getValue());
    }

    private double clampToLimits(double goalPosition) {
        double min = actuator.getPositionLimitMin();
        double max = actuator.getPositionLimitMax();
        double clamped = goalPosition;
        if (Double.isFinite(min)) clamped = Math.max(min, clamped);
        if (Double.isFinite(max)) clamped = Math.min(max, clamped);
        return clamped;
    }

    /**
     * Advances the profile and applies the tracking power through the
     * actuator. Call once per loop. Returns whether the actuator
     * wrote to hardware.
     */
    public boolean update(double dtSeconds) {
        double power = controller.calculate(actuator.getPosition(), dtSeconds);
        actuator.setPower(power);
        return actuator.update(dtSeconds);
    }

    /** Profile done and measured position within {@code tolerance} of the goal. */
    public boolean atGoal(double tolerance) {
        return controller.atGoal(actuator.getPosition(), tolerance);
    }

    public boolean isProfileFinished() { return controller.isProfileFinished(); }
    public boolean hasGoal() { return controller.hasGoal(); }
    public double getGoalPosition() { return controller.getGoalPosition(); }
    public ProfileState getSetpoint() { return controller.getSetpoint(); }

    /** Stops the actuator now and forgets the goal. */
    public void stop() {
        controller.reset();
        actuator.stopNow();
    }

    /** Forgets the goal without touching the actuator. */
    public void reset() {
        controller.reset();
    }
}
