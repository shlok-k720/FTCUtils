package com.rmsftc.utils.control;

import com.rmsftc.utils.config.Configurator;
import com.rmsftc.utils.config.vars.Var;

import java.util.Objects;
import java.util.function.DoubleSupplier;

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
    /** Gravity feedforward power; how it applies is {@link #gravityMode}. Same utility as {@link PositionController}. */
    public final Var<Double> kG = new Var<>(0.0);
    public final Var<GravityMode> gravityMode = new Var<>(GravityMode.NONE);
    /** Radians per position unit for COSINE (e.g. {@code 2*PI/ticksPerRev}); 1 if the supplier gives radians. */
    public final Var<Double> gravityAngleScale = new Var<>(1.0);
    /** Radians added to the COSINE angle; set so angle 0 is arm-horizontal. */
    public final Var<Double> gravityAngleOffset = new Var<>(0.0);
    private DoubleSupplier gravityAngleSupplier;

    private final Controller delegate;

    public VelocityController() {
        this(config -> {});
    }

    public VelocityController(Configurator<VelocityController> configurator) {
        Objects.requireNonNull(configurator, "configurator").configure(this);
        this.delegate = Controller.sum(pidf(), feedforward(),
                (setpoint, input) -> gravityFeedforward());
    }

    /** The PIDF part alone, using these gains (read live). Fresh state each call. */
    public Controller pidf() {
        return Controller.pidf(p::get, i::get, d::get, f::get);
    }

    /** The SVA feedforward part alone, using these gains (read live). Fresh state each call. */
    public Controller feedforward() {
        return Controller.feedforward(kS::get, kV::get, kA::get);
    }

    /** Elevator gravity: constant {@code kG} power holding against gravity. */
    public VelocityController setGravityConstant(double kG) {
        this.kG.set(kG); gravityMode.set(GravityMode.CONSTANT); return this;
    }

    /**
     * Arm gravity from a position source: {@code kG*cos(position*angleScale+angleOffset)}.
     * A velocity loop's input is velocity, so the arm angle needs its own
     * source (encoder ticks with {@code angleScale = 2*PI/ticksPerRev}).
     */
    public VelocityController setGravityArm(double kG, DoubleSupplier position,
                                            double angleScale, double angleOffset) {
        this.kG.set(kG); gravityMode.set(GravityMode.COSINE);
        gravityAngleScale.set(angleScale); gravityAngleOffset.set(angleOffset);
        gravityAngleSupplier = Objects.requireNonNull(position, "position");
        return this;
    }

    /** Arm gravity from an angle source (radians, 0 = horizontal), e.g. an absolute encoder. */
    public VelocityController setGravityArm(double kG, DoubleSupplier angleRadians) {
        return setGravityArm(kG, angleRadians, 1.0, 0.0);
    }

    public VelocityController clearGravity() {
        kG.set(0.0); gravityMode.set(GravityMode.NONE); gravityAngleSupplier = null; return this;
    }

    /** Gravity power right now (COSINE reads the angle/position source). */
    public double gravityFeedforward() {
        switch (gravityMode.get()) {
            case CONSTANT: return kG.get();
            case COSINE:
                double angle = gravityAngleSupplier == null ? 0.0
                        : gravityAngleSupplier.getAsDouble() * gravityAngleScale.get()
                        + gravityAngleOffset.get();
                return kG.get() * Math.cos(angle);
            default: return 0.0;
        }
    }

    /** Gravity power at measured {@code position} (position units), as on {@link PositionController}. */
    public double gravityFeedforward(double position) {
        switch (gravityMode.get()) {
            case CONSTANT: return kG.get();
            case COSINE:
                return kG.get() * Math.cos(position * gravityAngleScale.get()
                        + gravityAngleOffset.get());
            default: return 0.0;
        }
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
            c.kG.set(kG.get());
            c.gravityMode.set(gravityMode.get());
            c.gravityAngleScale.set(gravityAngleScale.get());
            c.gravityAngleOffset.set(gravityAngleOffset.get());
        });
        copy.gravityAngleSupplier = gravityAngleSupplier;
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
