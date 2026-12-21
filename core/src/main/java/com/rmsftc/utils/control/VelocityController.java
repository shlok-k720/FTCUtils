package com.rmsftc.utils.control;

import com.rmsftc.utils.config.Configurator;
import com.rmsftc.utils.config.vars.Var;

import java.util.Objects;

/**
 * A velocity loop as its own {@link Controller}: PID gains ({@code p},
 * {@code i}, {@code d}) plus SVA feedforward ({@code kS},
 * {@code kV}, {@code kA}), composed from the existing {@link Controller}
 * abstraction. The setpoint and measurement are encoder ticks per
 * second; the output is a motor power in [-1, 1] (before any limiter).
 * Motor facts ({@code ticksPerRev}, {@code maxVelocity}) are not gains
 * and live in {@link MotorConfig} instead.
 *
 * <pre>
 * VelocityController velocity = new VelocityController(c -&gt; {
 *     c.p.set(0.001);          // power per tick/sec of error
 *     c.kS.set(0.05);          // static-friction power
 *     c.kV.set(1.0 / 2800.0);  // power per tick/sec of target
 * });
 * // in the loop:
 * double power = velocity.evaluate(targetTicksPerSecond, measuredTicksPerSecond, dtSeconds);
 * </pre>
 *
 * <p>Gains are tunable {@link Var}s read live, so retuning a gain
 * retunes the loop. Defaults: all gains 0 (the loop commands zero power
 * until tuned — start with {@code kV} alone, then add {@code p}).
 *
 * <p>There is deliberately no constant {@code f} term and no gravity
 * {@code kG}: {@code kS * sign(target)} is the constant-power term
 * (zero at a zero target, so it never pushes at rest), and gravity
 * hold belongs to {@link PositionController}.
 *
 * <p><b>One controller per motor.</b> A velocity controller is stateful
 * (integral/derivative/feedforward-acceleration state), so never share
 * one between motors: an actuator {@link #claimOwnership(Object)
 * claims} its controller and a second claim throws. Use {@link #copy()}
 * to give another motor the same gains with its own state; the copy's
 * gains are independent {@link Var}s (retuning one does not retune the
 * other). {@link MotorConfig} is the opposite on purpose — shareable
 * motor facts, no state.
 */
public class VelocityController implements Controller {
    /** Proportional gain: power per (tick/sec) of velocity error. */
    public final Var<Double> p = new Var<>(0.0);
    /** Integral gain: power per (tick/sec &middot; second) of accumulated error. */
    public final Var<Double> i = new Var<>(0.0);
    /** Derivative gain: power per (tick/sec per second) of error change. */
    public final Var<Double> d = new Var<>(0.0);
    /** Static-friction feedforward power, applied as {@code kS * sign(target)}. */
    public final Var<Double> kS = new Var<>(0.0);
    /** Velocity feedforward: power per (tick/sec) of target velocity. */
    public final Var<Double> kV = new Var<>(0.0);
    /** Acceleration feedforward: power per (tick/sec per second) of target change. */
    public final Var<Double> kA = new Var<>(0.0);
    private final Controller delegate;

    public VelocityController() {
        this(config -> {});
    }

    public VelocityController(Configurator<VelocityController> configurator) {
        Objects.requireNonNull(configurator, "configurator").configure(this);
        this.delegate = Controller.sum(pid(), feedforward());
    }

    /** The PID part alone, using these gains (read live). Fresh state each call. */
    public Controller pid() {
        return Controller.pid(p::get, i::get, d::get);
    }

    /** The SVA feedforward part alone, using these gains (read live). Fresh state each call. */
    public Controller feedforward() {
        return Controller.feedforward(kS::get, kV::get, kA::get);
    }

    /** A new controller with the same gain values and fresh state, for another motor. */
    public VelocityController copy() {
        VelocityController copy = new VelocityController(c -> {
            c.p.set(p.get());
            c.i.set(i.get());
            c.d.set(d.get());
            c.kS.set(kS.get());
            c.kV.set(kV.get());
            c.kA.set(kA.get());
        });
        return copy;
    }

    @Override
    public double evaluate(double setpoint, double input) {
        return delegate.evaluate(setpoint, input);
    }

    @Override
    public double evaluate(double setpoint, double input, double dtSeconds) {
        return delegate.evaluate(setpoint, input, dtSeconds);
    }

    @Override
    public double evaluate(double error) {
        return delegate.evaluate(error);
    }

    @Override
    public double evaluateWithVelocity(double target, double error, double velocity) {
        return delegate.evaluateWithVelocity(target, error, velocity);
    }

    private Object owner;

    /**
     * Claims this controller for {@code owner} (an actuator). Claiming
     * again for the same owner is a no-op; claiming for a different
     * owner throws — a stateful controller shared between actuators
     * would mix their integral/derivative state. Use {@link #copy()}
     * to give another actuator the same gains. (Unlike
     * {@link MotorConfig}, which is shareable facts with no state.)
     */
    public VelocityController claimOwnership(Object owner) {
        Objects.requireNonNull(owner, "owner");
        if (this.owner != null && this.owner != owner) {
            throw new IllegalStateException(
                    "VelocityController already belongs to another actuator; "
                            + "use copy() for a second actuator with the same gains");
        }
        this.owner = owner;
        return this;
    }

    /** Whether an actuator has claimed this controller. */
    public boolean isClaimed() { return owner != null; }

    @Override
    public void reset() {
        delegate.reset();
    }
}
