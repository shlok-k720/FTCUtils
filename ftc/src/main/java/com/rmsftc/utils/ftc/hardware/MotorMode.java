package com.rmsftc.utils.ftc.hardware;

/**
 * How a {@link MotorEx} turns its stored target into a raw power each
 * {@link MotorEx#update(double)}. The built-in modes are
 * {@link MotorModes#POWER} (the target power, as set by
 * {@link MotorEx#setPower}) and {@link MotorModes#VELOCITY} (a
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
 * MotorMode hold = MotorModes.of("HOLD", (motor, dt) -&gt;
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
