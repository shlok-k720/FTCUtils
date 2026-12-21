package com.rmsftc.utils.control.profile;

import com.rmsftc.utils.config.Configurator;
import com.rmsftc.utils.config.vars.Var;
import com.rmsftc.utils.control.PositionController;
import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.PositionUnit;

import java.util.Objects;

/**
 * Follows a motion profile to a goal position: instead of asking a
 * {@link PositionController} to jump straight at the goal (full power,
 * then a hard stop), each loop this asks it to track where the
 * profile says the mechanism should be <em>now</em>, and adds
 * feedforward — power predicted from the profile's velocity and
 * acceleration ({@code kS}/{@code kV}/{@code kA}, exactly the gains
 * SysId characterization measures) — so the feedback loop only has to
 * correct small tracking errors.
 *
 * <pre>
 * ProfiledPositionController lift = new ProfiledPositionController(
 *         ProfileConstraints.of(2000, 8000, 60000), ProfileType.S_CURVE,
 *         c -&gt; { c.kS.set(0.05); c.kV.set(1.0 / 2800); });
 * lift.getPositionController().p.set(0.002);
 * lift.setGoal(3000, liftEncoderTicks, liftVelocityTicksPerSecond);
 * // in the loop:
 * double power = lift.calculate(liftEncoderTicks, dtSeconds);
 * motor.setPower(power);
 * if (lift.atGoal(liftEncoderTicks, 10)) { ... }
 * </pre>
 *
 * <p>Kotlin:
 * <pre>
 * val lift = ProfiledPositionController(
 *     ProfileConstraints.of(2000.0, 8000.0, 60000.0), ProfileType.S_CURVE) {
 *     it.kS.set(0.05); it.kV.set(1.0 / 2800)
 * }
 * </pre>
 *
 * <p>Retargeting mid-move ({@link #setGoal(double)} again) replans
 * from the profile's current state, so position and velocity stay
 * continuous. One controller per mechanism, like the
 * {@link PositionController} it owns (or is handed — an actuator's
 * own position controller, so gravity gains configured there keep
 * applying). Note the wrapped controller's own {@code kS} applies as
 * {@code kS * sign(error)}; when using this class's feedforward
 * {@code kS} (which follows the profile's direction of travel),
 * leave the wrapped one at zero so the two do not stack.
 *
 * <p>This is the pure-math half: it returns a power. To drive an
 * {@code Actuator} directly, use the ftc module's
 * {@code ProfiledActuatorController}.
 */
public class ProfiledPositionController {
    /** Static-friction feedforward power: {@code kS * sign(profile velocity)}, or sign of error at rest. */
    public final Var<Double> kS = new Var<>(0.0);
    /** Velocity feedforward: power per (position unit/sec) of profile velocity. */
    public final Var<Double> kV = new Var<>(0.0);
    /** Acceleration feedforward: power per (position unit/sec&sup2;) of profile acceleration. */
    public final Var<Double> kA = new Var<>(0.0);

    private ProfileConstraints constraints;
    private ProfileType type;
    private final PositionController positionController;
    private MotionProfile profile;
    private double elapsedSeconds;
    private double goalPosition;
    private double goalVelocity;
    private boolean hasGoal;

    public ProfiledPositionController(ProfileConstraints constraints, ProfileType type) {
        this(constraints, type, new PositionController(), config -> {});
    }

    public ProfiledPositionController(ProfileConstraints constraints, ProfileType type,
                                      Configurator<ProfiledPositionController> configurator) {
        this(constraints, type, new PositionController(), configurator);
    }

    /**
     * Wrapping an existing {@link PositionController} — e.g. an
     * actuator's own, so its gains and gravity setting are the ones
     * used. The controller is not claimed or copied; ownership stays
     * with whoever claimed it.
     */
    public ProfiledPositionController(ProfileConstraints constraints, ProfileType type,
                                      PositionController positionController,
                                      Configurator<ProfiledPositionController> configurator) {
        this.constraints = Objects.requireNonNull(constraints, "constraints");
        this.type = Objects.requireNonNull(type, "type");
        this.positionController =
                Objects.requireNonNull(positionController, "positionController");
        Objects.requireNonNull(configurator, "configurator").configure(this);
    }

    /** The feedback controller tracking the profile setpoint. Configure gains/gravity here. */
    public PositionController getPositionController() { return positionController; }

    public ProfileConstraints getConstraints() { return constraints; }
    public ProfileType getType() { return type; }

    /** New limits; an in-flight move replans from its current profile state. */
    public void setConstraints(ProfileConstraints newConstraints) {
        this.constraints = Objects.requireNonNull(newConstraints, "constraints");
        replanFromProfileState();
    }

    /** New profile shape; an in-flight move replans from its current profile state. */
    public void setType(ProfileType newType) {
        this.type = Objects.requireNonNull(newType, "type");
        replanFromProfileState();
    }

    /**
     * Starts a move to {@code goalPosition} (actuator units), planning
     * from the measured state — call this for the first goal and
     * whenever the mechanism may not be where the profile thinks.
     */
    public void setGoal(double goalPosition, double measuredPosition,
                        double measuredVelocity) {
        setGoal(goalPosition, 0.0, measuredPosition, measuredVelocity);
    }

    /** {@link #setGoal(double, double, double)} ending still moving at {@code goalVelocity}. */
    public void setGoal(double goalPosition, double goalVelocity,
                        double measuredPosition, double measuredVelocity) {
        this.goalPosition = goalPosition;
        this.goalVelocity = goalVelocity;
        this.hasGoal = true;
        this.profile = type.create(constraints,
                new ProfileState(measuredPosition, measuredVelocity, 0.0),
                goalPosition, goalVelocity);
        this.elapsedSeconds = 0.0;
        positionController.reset();
    }

    /**
     * Retargets mid-move, replanning from the profile's current state
     * (smooth even if the mechanism is tracking imperfectly). With no
     * move in flight this plans from rest at the goal — prefer
     * {@link #setGoal(double, double, double)} for the first goal.
     */
    public void setGoal(double goalPosition) {
        ProfileState start = profile != null
                ? profile.calculate(elapsedSeconds)
                : ProfileState.atRest(goalPosition);
        this.goalPosition = goalPosition;
        this.goalVelocity = 0.0;
        this.hasGoal = true;
        this.profile = type.create(constraints, start, goalPosition, 0.0);
        this.elapsedSeconds = 0.0;
    }

    /** {@link #setGoal(double, double, double)} with a typed goal, converted to the constraints' unit. */
    public void setGoal(NumericalValue<PositionUnit> goal, double measuredPosition,
                        double measuredVelocity) {
        Objects.requireNonNull(goal, "goal");
        setGoal(goal.convertTo(constraints.getPositionUnit()).getValue(),
                measuredPosition, measuredVelocity);
    }

    public boolean hasGoal() { return hasGoal; }
    public double getGoalPosition() { return goalPosition; }
    public double getGoalVelocity() { return goalVelocity; }

    /** The current plan, or {@code null} before the first goal. */
    public MotionProfile getProfile() { return profile; }

    /** Seconds into the current move. */
    public double getElapsedSeconds() { return elapsedSeconds; }

    /** Where the profile says the mechanism should be now. */
    public ProfileState getSetpoint() {
        return profile == null ? ProfileState.ZERO : profile.calculate(elapsedSeconds);
    }

    /** Whether the profile itself has run out (the mechanism may still be settling). */
    public boolean isProfileFinished() {
        return profile == null || profile.isFinished(elapsedSeconds);
    }

    /**
     * Profile done <em>and</em> measured position within
     * {@code tolerance} (actuator units) of the goal.
     */
    public boolean atGoal(double measuredPosition, double tolerance) {
        return hasGoal && isProfileFinished()
                && Math.abs(goalPosition - measuredPosition) <= Math.abs(tolerance);
    }

    /**
     * Advances the profile by {@code dtSeconds} and returns the power
     * to apply: feedback tracking the profile setpoint plus
     * {@code kS/kV/kA} feedforward from the profile state. A
     * non-positive or non-finite dt does not advance the profile.
     * Before any goal, returns zero.
     */
    public double calculate(double measuredPosition, double dtSeconds) {
        if (profile == null) return 0.0;
        if (Double.isFinite(dtSeconds) && dtSeconds > 0.0) {
            elapsedSeconds += dtSeconds;
        }
        ProfileState setpoint = profile.calculate(elapsedSeconds);
        double feedback = positionController.evaluate(
                setpoint.position, measuredPosition, dtSeconds);
        // kS follows travel direction; at rest (profile start/end) it
        // follows the error sign instead, so static friction does not
        // leave a steady-state offset the P term alone cannot break.
        double frictionSign = setpoint.velocity != 0.0
                ? Math.signum(setpoint.velocity)
                : Math.signum(setpoint.position - measuredPosition);
        double feedforward = kS.get() * frictionSign
                + kV.get() * setpoint.velocity
                + kA.get() * setpoint.acceleration;
        return feedback + feedforward;
    }

    /** Forgets the goal and resets the feedback controller. */
    public void reset() {
        profile = null;
        hasGoal = false;
        elapsedSeconds = 0.0;
        positionController.reset();
    }

    private void replanFromProfileState() {
        if (profile != null && hasGoal) {
            ProfileState start = profile.calculate(elapsedSeconds);
            profile = type.create(constraints, start, goalPosition, goalVelocity);
            elapsedSeconds = 0.0;
        }
    }
}
