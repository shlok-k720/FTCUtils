package com.rmsftc.utils.control;

import com.rmsftc.utils.config.Configurator;
import com.rmsftc.utils.config.vars.Var;

import java.util.Objects;

/**
 * A velocity loop as its own {@link Controller}: PIDF gains ({@code p},
 * {@code i}, {@code d}, {@code f}) plus SVA feedforward ({@code kS},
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
 * <p><b>One controller per motor.</b> A velocity controller is stateful
 * (integral/derivative/feedforward-acceleration state), so never share
 * one between motors. Use {@link #copy()} to give another motor the same
 * gains with its own state; the copy's gains are independent {@link Var}s
 * (retuning one does not retune the other).
 */
public class VelocityController implements Controller {
    /** Proportional gain: power per (tick/sec) of velocity error. */
    public final Var<Double> p = new Var<>(0.0);
    /** Integral gain: power per (tick/sec &middot; second) of accumulated error. */
    public final Var<Double> i = new Var<>(0.0);
    /** Derivative gain: power per (tick/sec per second) of error change. */
    public final Var<Double> d = new Var<>(0.0);
    /** Constant feedforward power, added whatever the target is. */
    public final Var<Double> f = new Var<>(0.0);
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
        this.delegate = Controller.sum(pidf(), feedforward());
    }

    /** The PIDF part alone, using these gains (read live). Fresh state each call. */
    public Controller pidf() {
        return Controller.pidf(p::get, i::get, d::get, f::get);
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
            c.f.set(f.get());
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
    public double evaluateWithVelocity(double setpoint, double input, double velocity) {
        return delegate.evaluateWithVelocity(setpoint, input, velocity);
    }

    @Override
    public void reset() {
        delegate.reset();
    }
}
