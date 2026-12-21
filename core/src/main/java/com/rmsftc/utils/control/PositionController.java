package com.rmsftc.utils.control;

import com.rmsftc.utils.config.Configurator;
import com.rmsftc.utils.config.vars.Var;

import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * A position loop as its own {@link Controller}: PIDF gains ({@code p},
 * {@code i}, {@code d}, {@code f}) plus a static-friction term
 * ({@code kS}, applied as {@code kS * sign(error)} to overcome static
 * friction near the target) plus a gravity feedforward ({@code kG}):
 * {@link GravityMode#CONSTANT} for an elevator (always {@code kG}), or
 * {@link GravityMode#COSINE} for a pivoting arm
 * ({@code kG * cos(angle)}, angle 0 = arm horizontal). Setpoint and measurement
 * are in the actuator's position units (motor encoder ticks, servo
 * 0..1, radians — whatever the actuator reports); output is a power.
 *
 * <pre>
 * PositionController lift = new PositionController(c -&gt; {
 *     c.p.set(0.002);   // power per tick of error
 *     c.kS.set(0.05);
 *     c.setGravityConstant(0.12);              // elevator
 *     // arm instead: c.setGravityArm(0.25, Math.PI * 2 / 560.0, 0.0);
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
    /** Gravity feedforward power; how it applies is {@link #gravityMode}. */
    public final Var<Double> kG = new Var<>(0.0);
    public final Var<GravityMode> gravityMode = new Var<>(GravityMode.NONE);
    /** Radians per position unit for COSINE (e.g. {@code 2*PI/ticksPerRev}); 1 if input is radians. */
    public final Var<Double> gravityAngleScale = new Var<>(1.0);
    /** Radians added to the COSINE angle; set so angle 0 is arm-horizontal. */
    public final Var<Double> gravityAngleOffset = new Var<>(0.0);
    private DoubleSupplier gravityAngleSupplier;

    private final Controller delegate;

    public PositionController() { this(config -> {}); }

    public PositionController(Configurator<PositionController> configurator) {
        Objects.requireNonNull(configurator, "configurator").configure(this);
        this.delegate = Controller.sum(pidf(),
                (setpoint, input) -> kS.get() * Math.signum(setpoint - input),
                (setpoint, input) -> gravityFeedforward(input));
    }

    public Controller pidf() {
        return Controller.pidf(p::get, i::get, d::get, f::get);
    }

    /** Elevator gravity: constant {@code kG} power holding against gravity. */
    public PositionController setGravityConstant(double kG) {
        this.kG.set(kG); gravityMode.set(GravityMode.CONSTANT); return this;
    }

    /** Arm gravity from measured position: {@code kG*cos(input*angleScale+angleOffset)}. */
    public PositionController setGravityArm(double kG, double angleScale, double angleOffset) {
        this.kG.set(kG); gravityMode.set(GravityMode.COSINE);
        gravityAngleScale.set(angleScale); gravityAngleOffset.set(angleOffset);
        gravityAngleSupplier = null; return this;
    }

    /** Arm gravity from an angle source (radians, 0 = horizontal), e.g. an absolute encoder. */
    public PositionController setGravityArm(double kG, DoubleSupplier angleRadians) {
        this.kG.set(kG); gravityMode.set(GravityMode.COSINE);
        gravityAngleSupplier = Objects.requireNonNull(angleRadians, "angleRadians");
        return this;
    }

    public PositionController clearGravity() {
        kG.set(0.0); gravityMode.set(GravityMode.NONE); gravityAngleSupplier = null; return this;
    }

    /** Gravity power at measured {@code input} (position units). */
    public double gravityFeedforward(double input) {
        switch (gravityMode.get()) {
            case CONSTANT: return kG.get();
            case COSINE:
                double angle = gravityAngleSupplier != null ? gravityAngleSupplier.getAsDouble()
                        : input * gravityAngleScale.get() + gravityAngleOffset.get();
                return kG.get() * Math.cos(angle);
            default: return 0.0;
        }
    }

    public PositionController copy() {
        PositionController copy = new PositionController(c -> {
            c.p.set(p.get()); c.i.set(i.get()); c.d.set(d.get());
            c.f.set(f.get()); c.kS.set(kS.get()); c.kG.set(kG.get());
            c.gravityMode.set(gravityMode.get());
            c.gravityAngleScale.set(gravityAngleScale.get());
            c.gravityAngleOffset.set(gravityAngleOffset.get());
        });
        copy.gravityAngleSupplier = gravityAngleSupplier;
        return copy;
    }

    @Override public double evaluate(double setpoint, double input) {
        return delegate.evaluate(setpoint, input);
    }

    @Override public double evaluate(double setpoint, double input, double dtSeconds) {
        return delegate.evaluate(setpoint, input, dtSeconds);
    }

    @Override public double evaluateWithVelocity(double setpoint, double input, double velocity) {
        return delegate.evaluateWithVelocity(setpoint, input, velocity);
    }

    @Override public void reset() { delegate.reset(); }
}
