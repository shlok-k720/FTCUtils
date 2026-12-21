package com.rmsftc.utils.ftc.hardware;

/**
 * How a {@link MotorEx} turns its stored target into a raw power each
 * {@link MotorEx#update(double)}. The built-in modes are
 * {@link #POWER} (the target power, as set by
 * {@link MotorEx#setPower}) and {@link #VELOCITY} (a
 * {@code Controller} loop on encoder velocity, as set by
 * {@link MotorEx#setVelocity}); custom modes implement this interface and
 * register with {@link MotorModes#register(String, MotorMode)} (globally)
 * or {@link MotorEx#registerMode(String, MotorMode)} (one motor).
 *
 * <p>A mode only <em>computes</em> the raw power. Whatever it returns
 * still goes through the motor's {@code Limiter} (rate/output limits) and
 * {@code PowerCache} (skip unchanged writes) in {@code update(dt)}, so a
 * custom mode cannot bypass rate limiting or spam bus writes. Return a
 * non-finite power to write nothing this loop (the motor holds its last
 * written power).
 *
 * <pre>
 * // Position hold: power proportional to encoder error, clamped.
 * MotorMode hold = MotorMode.of("HOLD", (motor, dt) -&gt;
 *         Math.max(-0.5, Math.min(0.5, 0.01 * (targetTicks - motor.getPosition()))));
 * shooter.registerMode("HOLD", hold);
 * shooter.setMode("HOLD");
 * // ... later, either of these leaves HOLD cleanly:
 * shooter.setPower(0.0);        // -&gt; POWER
 * shooter.setVelocity(1400);    // -&gt; VELOCITY
 * </pre>
 *
 * <p>Built-in modes are stateless singletons shared by every motor; all
 * per-motor state (targets, controller integral) lives on the
 * {@link MotorEx}. A custom mode that keeps its own state must therefore
 * be registered per motor ({@link MotorEx#registerMode}), not globally,
 * or motors would share that state. {@link #onEnter}/{@link #onExit} are
 * the place to reset such state.
 */
@FunctionalInterface
public interface MotorMode {
    /** Raw power is the target from {@link MotorEx#setPower(double)}. */
    MotorMode POWER = new MotorMode() {
        @Override public double computePower(MotorEx motor, double dtSeconds) {
            return motor.getTargetPower();
        }
        @Override public String name() { return "POWER"; }
        @Override public String toString() { return "MotorMode.POWER"; }
    };

    /**
     * Raw power is the motor's velocity controller evaluated at the target,
     * against the encoder-measured velocity, with the loop dt.
     * Entering this mode resets the controller.
     */
    MotorMode VELOCITY = new MotorMode() {
        @Override public double computePower(MotorEx motor, double dtSeconds) {
            double target = motor.getMotorConfig()
                    .clampVelocity(motor.getTargetVelocity());
            return motor.getVelocityController()
                    .evaluate(target, motor.getVelocity(), dtSeconds);
        }
        @Override public String name() { return "VELOCITY"; }
        @Override public void onEnter(MotorEx motor) {
            motor.getVelocityController().reset();
        }
        @Override public String toString() { return "MotorMode.VELOCITY"; }
    };

    /**
     * Raw power is the position controller evaluated at the
     * (limit-clamped) target ticks against the encoder position.
     * Entering resets the position controller.
     */
    MotorMode POSITION = new MotorMode() {
        @Override public double computePower(MotorEx motor, double dtSeconds) {
            double target = motor.clampPositionTarget(motor.getTargetPosition());
            return motor.getPositionController()
                    .evaluate(target, motor.getPosition(), dtSeconds);
        }
        @Override public String name() { return "POSITION"; }
        @Override public void onEnter(MotorEx motor) {
            motor.getPositionController().reset();
        }
        @Override public String toString() { return "MotorMode.POSITION"; }
    };

    /** Wraps a lambda (or any mode) with a name, keeping its enter/exit hooks. */
    static MotorMode of(String name, MotorMode mode) {
        java.util.Objects.requireNonNull(name, "name");
        java.util.Objects.requireNonNull(mode, "mode");
        return new MotorMode() {
            @Override public double computePower(MotorEx motor, double dtSeconds) {
                return mode.computePower(motor, dtSeconds);
            }
            @Override public String name() { return name; }
            @Override public void onEnter(MotorEx motor) { mode.onEnter(motor); }
            @Override public void onExit(MotorEx motor) { mode.onExit(motor); }
            @Override public String toString() { return "MotorMode[" + name + "]"; }
        };
    }

    default MotorMode withName(String name) {
        return of(name, this);
    }

    /**
     * The raw power for this loop, before the motor's limiter and power
     * cache. {@code dtSeconds} is the loop dt passed to
     * {@link MotorEx#update(double)}.
     */
    double computePower(MotorEx motor, double dtSeconds);

    /** Display/registry name. Built-ins are {@code "POWER"} and {@code "VELOCITY"}. */
    default String name() {
        return "CUSTOM";
    }

    /** Called once when the motor switches into this mode (not on re-selecting it). */
    default void onEnter(MotorEx motor) {}

    /** Called once when the motor switches out of this mode. */
    default void onExit(MotorEx motor) {}
}
