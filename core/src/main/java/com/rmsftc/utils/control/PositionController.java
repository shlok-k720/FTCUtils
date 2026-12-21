package com.rmsftc.utils.control;

import com.rmsftc.utils.config.Configurator;
import com.rmsftc.utils.config.vars.Var;

import java.util.Objects;

/**
 * A position loop as its own {@link Controller}: PIDF gains ({@code p},
 * {@code i}, {@code d}, {@code f}) plus a static-friction term
 * ({@code kS}, applied as {@code kS * sign(error)} so a lift/arm can
 * overcome gravity/friction near the target). Setpoint and measurement
 * are in the actuator's position units (motor encoder ticks, servo
 * 0..1, radians — whatever the actuator reports); output is a power.
 *
 * <pre>
 * PositionController lift = new PositionController(c -&gt; {
 *     c.p.set(0.002);   // power per tick of error
 *     c.kS.set(0.05);
 * });
 * double power = lift.evaluate(targetTicks, measuredTicks, dtSeconds);
 * </pre>
 *
 * <p>One controller per actuator (stateful integral/derivative);
 * {@link #copy()} for the same gains with fresh state. Defaults are
 * all-zero gains: no power until tuned, start with {@code p}.
 */
public class PositionController implements Controller {
    public final Var<Double> p = new Var<>(0.0);
    public final Var<Double> i = new Var<>(0.0);
    public final Var<Double> d = new Var<>(0.0);
    public final Var<Double> f = new Var<>(0.0);
    /** Static-friction power, applied as {@code kS * sign(setpoint - input)}. */
    public final Var<Double> kS = new Var<>(0.0);

    private final Controller delegate;

    public PositionController() { this(config -> {}); }

    public PositionController(Configurator<PositionController> configurator) {
        Objects.requireNonNull(configurator, "configurator").configure(this);
        this.delegate = Controller.sum(pidf(),
                (setpoint, input) -> kS.get() * Math.signum(setpoint - input));
    }

    public Controller pidf() {
        return Controller.pidf(p::get, i::get, d::get, f::get);
    }

    public PositionController copy() {
        return new PositionController(c -> {
            c.p.set(p.get()); c.i.set(i.get()); c.d.set(d.get());
            c.f.set(f.get()); c.kS.set(kS.get());
        });
    }

    @Override public double evaluate(double setpoint, double input) {
        return delegate.evaluate(setpoint, input);
    }

    @Override public double evaluate(double setpoint, double input, double dtSeconds) {
        return delegate.evaluate(setpoint, input, dtSeconds);
    }

    @Override public void reset() { delegate.reset(); }
}
