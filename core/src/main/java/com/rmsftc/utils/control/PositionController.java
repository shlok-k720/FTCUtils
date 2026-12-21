package com.rmsftc.utils.control;

import com.rmsftc.utils.config.Configurator;
import com.rmsftc.utils.config.vars.Var;

import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * A position loop as its own {@link Controller}: PID gains ({@code p},
 * {@code i}, {@code d}) plus a static-friction term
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
 * <p>There is deliberately no constant {@code f} term: a constant
 * power is {@link #setGravityConstant(double)} (elevator hold), and a
 * direction-dependent constant is {@code kS} — a third constant would
 * only duplicate those two.
 *
 * <p>One controller per actuator (stateful integral/derivative);
 * {@link #copy()} for the same gains with fresh state. An actuator
 * {@link #claimOwnership(Object) claims} its controller, so handing
 * the same instance to a second actuator throws instead of silently
 * sharing integral state. Defaults are all-zero gains: no power
 * until tuned, start with {@code p}.
 */
public class PositionController implements Controller {
    public final Var<Double> p = new Var<>(0.0);
    public final Var<Double> i = new Var<>(0.0);
    public final Var<Double> d = new Var<>(0.0);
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
        Controller staticFriction = new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                return kS.get() * Math.signum(setpoint - input);
            }
            @Override public double evaluate(double error) {
                return kS.get() * Math.signum(error);
            }
            @Override public double evaluateWithVelocity(double target, double error,
                                                         double velocity) {
                return kS.get() * Math.signum(error);
            }
        };
        Controller gravity = new Controller() {
            @Override public double evaluate(double setpoint, double input) {
                return gravityFeedforward(input);
            }
            @Override public double evaluate(double error) {
                // No measured position known; constant gravity is exact,
                // cosine gravity is evaluated at position 0. Prefer the
                // (setpoint, input) form for an arm.
                return gravityFeedforward(0.0);
            }
            @Override public double evaluateWithVelocity(double target, double error,
                                                         double velocity) {
                // Measured position = target - error.
                return gravityFeedforward(target - error);
            }
        };
        this.delegate = Controller.sum(pid(), staticFriction, gravity);
    }

    /** The PID part alone, using these gains (read live). Fresh state each call. */
    public Controller pid() {
        return Controller.pid(p::get, i::get, d::get);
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
            c.kS.set(kS.get()); c.kG.set(kG.get());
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

    @Override public double evaluate(double error) {
        return delegate.evaluate(error);
    }

    @Override public double evaluateWithVelocity(double target, double error, double velocity) {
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
    public PositionController claimOwnership(Object owner) {
        Objects.requireNonNull(owner, "owner");
        if (this.owner != null && this.owner != owner) {
            throw new IllegalStateException(
                    "PositionController already belongs to another actuator; "
                            + "use copy() for a second actuator with the same gains");
        }
        this.owner = owner;
        return this;
    }

    /** Whether an actuator has claimed this controller. */
    public boolean isClaimed() { return owner != null; }

    @Override public void reset() { delegate.reset(); }
}
