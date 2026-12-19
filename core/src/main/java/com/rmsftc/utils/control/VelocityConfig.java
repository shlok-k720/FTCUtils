package com.rmsftc.utils.control;

import com.rmsftc.utils.config.Configuration;
import com.rmsftc.utils.config.Configurator;
import com.rmsftc.utils.config.vars.Var;

/**
 * Configuration for a velocity loop: PIDF gains ({@code p}, {@code i},
 * {@code d}, {@code f}) plus SVA feedforward ({@code kS}, {@code kV},
 * {@code kA}), as tunable {@link Var}s read live by the controller built
 * from this config. The setpoint and measurement are encoder ticks per
 * second; the output is a motor power in [-1, 1] (before any limiter).
 *
 * <pre>
 * VelocityConfig velocity = new VelocityConfig(c -&gt; {
 *     c.p.set(0.001);            // power per tick/sec of error
 *     c.kS.set(0.05);            // static-friction power
 *     c.kV.set(1.0 / 2800.0);    // power per tick/sec of target
 *     c.ticksPerRev.set(537.7);  // for RPM conversion (0 = ask the motor)
 * });
 * Controller controller = velocity.controller();
 * // in the loop:
 * double power = controller.evaluate(targetTicksPerSecond, measuredTicksPerSecond, dtSeconds);
 * </pre>
 *
 * <p>Defaults: all gains 0 (the loop commands zero power until tuned —
 * start with {@code kV} alone, then add {@code p}), {@code ticksPerRev}
 * 0 meaning "read it from the motor type", {@code maxVelocity} infinite
 * (no clamp on the target velocity).
 *
 * <p>One config may be shared between motors: each motor builds its own
 * stateful {@link Controller} from it via {@link #controller()}, and
 * retuning a gain here retunes every motor using the config. Never share
 * a built controller between motors — its integral/derivative state is
 * per-motor.
 *
 * <p>Note: the fields are assigned in {@link #defaults()}, not at
 * declaration — defaults() runs from the superclass constructor, before
 * field initializers run, so declaring them with initializers would leave
 * them null when defaults() executes.
 */
public class VelocityConfig extends Configuration<VelocityConfig> {
    /** Proportional gain: power per (tick/sec) of velocity error. */
    public Var<Double> p;
    /** Integral gain: power per (tick/sec &middot; second) of accumulated error. */
    public Var<Double> i;
    /** Derivative gain: power per (tick/sec per second) of error change. */
    public Var<Double> d;
    /** Constant feedforward power, added whatever the target is. */
    public Var<Double> f;
    /** Static-friction feedforward power, applied as {@code kS * sign(target)}. */
    public Var<Double> kS;
    /** Velocity feedforward: power per (tick/sec) of target velocity. */
    public Var<Double> kV;
    /** Acceleration feedforward: power per (tick/sec per second) of target change. */
    public Var<Double> kA;
    /**
     * Encoder ticks per output-shaft revolution, for RPM conversion.
     * 0 (default) means read it from the motor's configuration type.
     */
    public Var<Double> ticksPerRev;
    /** Clamp on the magnitude of the target velocity, ticks/sec. Default infinite. */
    public Var<Double> maxVelocity;

    public VelocityConfig() {
        this(config -> {});
    }

    public VelocityConfig(Configurator<VelocityConfig> configurator) {
        super(configurator);
    }

    @Override
    public void defaults() {
        p = new Var<>(0.0);
        i = new Var<>(0.0);
        d = new Var<>(0.0);
        f = new Var<>(0.0);
        kS = new Var<>(0.0);
        kV = new Var<>(0.0);
        kA = new Var<>(0.0);
        ticksPerRev = new Var<>(0.0);
        maxVelocity = new Var<>(Double.POSITIVE_INFINITY);
    }

    /** The PIDF part alone, using these gains (read live). */
    public Controller pidf() {
        return Controller.pidf(p::get, i::get, d::get, f::get);
    }

    /** The SVA feedforward part alone, using these gains (read live). */
    public Controller feedforward() {
        return Controller.feedforward(kS::get, kV::get, kA::get);
    }

    /**
     * The full velocity controller: PIDF + SVA feedforward, composed with
     * the existing {@link Controller} abstraction. Each call returns a new
     * stateful controller — one per motor.
     */
    public Controller controller() {
        return Controller.sum(pidf(), feedforward());
    }
}
