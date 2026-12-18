package com.rmsftc.utils.ftc.hardware;

import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.rmsftc.utils.control.Limiter;
import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.control.PowerCache;

import java.util.Objects;

/**
 * A {@link DcMotorEx} plus the two things robot loops usually wrap around
 * one: a {@link Limiter} (rate/output limiting of the power target) and a
 * {@link PowerCache} (skip power writes that would not change anything).
 *
 * <p>Usage mirrors the old {@code SmartMotor} split: {@link #setPower}
 * stores the target, {@link #update(double)} once per loop pushes it
 * through the limiter and writes to the motor only when the limited power
 * differs enough from the last written power (see {@link PowerCache} for
 * the exact rules, including exact-zero always writing and non-finite
 * powers never writing).
 *
 * <pre>
 * MotorEx shooter = new MotorEx(hardwareMap.get(DcMotorEx.class, "shooter"),
 *         new LimiterConfig(c -&gt; c.maxRate.set(3.0)));
 * // in the loop:
 * shooter.setPower(targetPower);
 * shooter.update(dtSeconds);
 * </pre>
 *
 * <p><b>One limiter and one cache per motor.</b> Both are stateful ("what
 * was this motor last told, and how far may it move this step"), so never
 * share a {@link Limiter} or {@link PowerCache} instance between motors —
 * the second motor's writes would be suppressed or rate-limited against
 * the first motor's state. Sharing a {@link LimiterConfig} is fine and
 * intended: each motor builds its own limiter from it, and retuning the
 * config retunes every motor using it.
 *
 * <p><b>Not a {@code DcMotorEx}.</b> This is a wrapper, deliberately not a
 * subclass or implementation of the SDK interface: encoder, mode, PIDF,
 * and direction setup stay on the real motor ({@link #getMotor()}), and
 * {@link #getPower()} here returns the <em>target</em>, not the applied
 * power {@code DcMotorEx.getPower()} would report (that is
 * {@link #getAppliedPower()}). Code that needs the SDK type should keep
 * the {@code DcMotorEx} it constructed this from.
 *
 * <p>Not thread-safe: drive it from the OpMode loop thread.
 */
public class MotorEx {
    private final DcMotorEx motor;
    private final Limiter limiter;
    private final PowerCache cache;
    private double targetPower = 0.0;

    /**
     * Primary constructor. The limiter and cache become this motor's own;
     * do not share either with another motor.
     */
    public MotorEx(DcMotorEx motor, Limiter limiter, PowerCache cache) {
        // Fail here, where the wiring mistake is, not as an NPE in
        // update() loops later.
        this.motor = Objects.requireNonNull(motor, "motor");
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.cache = Objects.requireNonNull(cache, "cache");
    }

    /** A motor with the given limiter and a default {@link PowerCache}. */
    public MotorEx(DcMotorEx motor, Limiter limiter) {
        this(motor, limiter, new PowerCache());
    }

    /** A motor with the given limiter and a {@link PowerCache} of the given epsilon. */
    public MotorEx(DcMotorEx motor, Limiter limiter, double epsilon) {
        this(motor, limiter, new PowerCache(epsilon));
    }

    /**
     * A motor with its own limiter built from {@code config} (share the
     * config between motors freely; each gets its own limiter) and a
     * default {@link PowerCache}.
     */
    public MotorEx(DcMotorEx motor, LimiterConfig config) {
        this(motor, Objects.requireNonNull(config, "config").limiter(), new PowerCache());
    }

    /** A motor with default limiting (unlimited rate, power in [-1, 1]) and caching. */
    public MotorEx(DcMotorEx motor) {
        this(motor, new LimiterConfig());
    }

    /** Sets the wanted power. Nothing reaches the motor until {@link #update(double)}. */
    public void setPower(double power) {
        this.targetPower = power;
    }

    /**
     * The wanted power from the last {@link #setPower(double)} — the
     * <em>target</em>, not what the motor was last told. For that, see
     * {@link #getAppliedPower()}.
     */
    public double getPower() {
        return targetPower;
    }

    /** Alias for {@link #getPower()}, named for what it returns. */
    public double getTargetPower() {
        return targetPower;
    }

    /**
     * The power last actually written to the motor, or NaN if nothing has
     * been written yet (or since {@link #reset()}).
     */
    public double getAppliedPower() {
        return cache.getLastWritten();
    }

    /**
     * Pushes the target through the limiter and writes the result to the
     * motor if it differs enough from the last written power. Call once
     * per loop with the loop's dt in seconds.
     *
     * @return whether a power write was actually sent to the motor
     */
    public boolean update(double dtSeconds) {
        double limited = limiter.limit(targetPower, dtSeconds);
        if (!cache.shouldWrite(limited)) {
            return false;
        }
        motor.setPower(limited);
        cache.recordWritten(limited);
        return true;
    }

    /**
     * Writes the limiter's current output to the motor immediately,
     * bypassing the cache's epsilon. Use after changing something behind
     * the cache's back (motor mode/direction, another writer) when the
     * current power must be re-sent even though it has not changed.
     *
     * @return whether a write was sent (false only if the current output
     *         is non-finite, which is never written)
     */
    public boolean flush() {
        double current = limiter.get();
        if (!Double.isFinite(current)) {
            return false;
        }
        motor.setPower(current);
        cache.recordWritten(current);
        return true;
    }

    /**
     * Stops the motor by ramping: sets the target to zero, so the next
     * {@link #update(double)} calls ramp the applied power down at the
     * limiter's rate. For an immediate stop, see {@link #stopNow()}.
     */
    public void stop() {
        targetPower = 0.0;
    }

    /**
     * Stops the motor now: target and limiter reset to zero and zero is
     * written to the motor immediately, whatever the cache last recorded.
     */
    public void stopNow() {
        targetPower = 0.0;
        limiter.reset(0.0);
        motor.setPower(0.0);
        cache.recordWritten(0.0);
    }

    /**
     * Resets target, limiter, and cache without writing to the motor. The
     * next {@link #update(double)} writes even if the power is unchanged,
     * because the cache no longer remembers the last write.
     */
    public void reset() {
        targetPower = 0.0;
        limiter.reset(0.0);
        cache.invalidate();
    }

    /** The wrapped motor, for encoder/mode/PIDF/direction setup. */
    public DcMotorEx getMotor() {
        return motor;
    }

    /** This motor's own limiter. Do not share it with another motor. */
    public Limiter getLimiter() {
        return limiter;
    }

    /** This motor's own power cache. Do not share it with another motor. */
    public PowerCache getCache() {
        return cache;
    }
}
