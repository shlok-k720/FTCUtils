package com.rmsftc.utils.ftc.hardware;

import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.rmsftc.utils.control.Controller;
import com.rmsftc.utils.control.Limiter;
import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.control.PowerCache;
import com.rmsftc.utils.control.VelocityConfig;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A {@link DcMotorEx} plus the things robot loops usually wrap around one:
 * a {@link MotorMode} that computes the raw power each loop (target power,
 * a velocity loop, or a custom mode), a {@link Limiter} (rate/output
 * limiting of that power), and a {@link PowerCache} (skip power writes
 * that would not change anything).
 *
 * <p>Power mode (the default) mirrors the old {@code SmartMotor} split:
 * {@link #setPower} stores the target, {@link #update(double)} once per
 * loop pushes it through the limiter and writes to the motor only when
 * the limited power differs enough from the last written power (see
 * {@link PowerCache} for the exact rules, including exact-zero always
 * writing and non-finite powers never writing).
 *
 * <pre>
 * MotorEx shooter = new MotorEx(hardwareMap.get(DcMotorEx.class, "shooter"),
 *         new LimiterConfig(c -&gt; c.maxRate.set(3.0)));
 * // in the loop:
 * shooter.setPower(targetPower);
 * shooter.update(dtSeconds);
 * </pre>
 *
 * <p>Velocity mode runs a closed loop on the encoder instead.
 * {@link #setVelocity(double)} takes ticks/sec ({@link #setVelocityRpm}
 * for RPM); each {@code update(dt)} evaluates the velocity
 * {@link Controller} — PIDF + SVA feedforward ({@code kS}/{@code kV}/
 * {@code kA}) from the {@link VelocityConfig}, or any controller set with
 * {@link #setVelocityController} — at the target against the measured
 * encoder velocity, and the resulting power still goes through the same
 * limiter and cache:
 *
 * <pre>
 * MotorEx shooter = new MotorEx(hardwareMap.get(DcMotorEx.class, "shooter"),
 *         new LimiterConfig(),
 *         new VelocityConfig(c -&gt; {
 *             c.p.set(0.001);
 *             c.kS.set(0.05);
 *             c.kV.set(1.0 / 2800.0);
 *             c.ticksPerRev.set(537.7);
 *         }));
 * // in the loop:
 * shooter.setVelocityRpm(3000);
 * shooter.update(dtSeconds);
 * double rpm = shooter.getVelocityRpm();
 * </pre>
 *
 * <p><b>Mode switches are clean.</b> {@code setPower} always enters
 * {@link MotorModes#POWER} and {@code setVelocity} always enters
 * {@link MotorModes#VELOCITY}, from whatever mode (including a custom
 * one) was active; {@link #setMode(MotorMode)} / {@link #setMode(String)}
 * switch explicitly. Entering VELOCITY resets the controller (no stale
 * integral/derivative), the old mode's {@code onExit} and the new mode's
 * {@code onEnter} fire once, and the limiter/cache are left alone so the
 * applied power stays continuous across the switch. Custom modes
 * register globally ({@link MotorModes#register}) or per motor
 * ({@link #registerMode(String, MotorMode)}).
 *
 * <p><b>One limiter, cache, and velocity controller per motor.</b> All
 * three are stateful ("what was this motor last told, and how far may it
 * move this step"), so never share those instances between motors — the
 * second motor's writes would be suppressed or rate-limited against the
 * first motor's state. Sharing a {@link LimiterConfig} or
 * {@link VelocityConfig} is fine and intended: each motor builds its own
 * limiter/controller from it, and retuning the config retunes every
 * motor using it.
 *
 * <p><b>Not a {@code DcMotorEx}.</b> This is a wrapper, deliberately not a
 * subclass or implementation of the SDK interface: encoder reset, SDK
 * run-mode, and direction setup stay on the real motor
 * ({@link #getMotor()}). {@link #getPower()} is the power the wrapped
 * motor itself reports; the stored targets are {@link #getTargetPower()}
 * / {@link #getTargetVelocity()}, and {@link #getAppliedPower()} is the
 * last power actually written. Code that needs the SDK type should keep
 * the {@code DcMotorEx} it constructed this from.
 *
 * <p>Not thread-safe: drive it from the OpMode loop thread.
 */
public class MotorEx {
    private final DcMotorEx motor;
    private final Limiter limiter;
    private final PowerCache cache;
    private final Map<String, MotorMode> customModes = new LinkedHashMap<>();
    private VelocityConfig velocityConfig;
    private Controller velocityController;
    private MotorMode mode = MotorModes.POWER;
    private double targetPower = 0.0;
    private double targetVelocity = 0.0;

    /**
     * Primary constructor. The limiter and cache become this motor's own;
     * do not share either with another motor. The velocity controller is
     * built from {@code velocityConfig} (share the config freely).
     */
    public MotorEx(DcMotorEx motor, Limiter limiter, PowerCache cache,
                   VelocityConfig velocityConfig) {
        // Fail here, where the wiring mistake is, not as an NPE in
        // update() loops later.
        this.motor = Objects.requireNonNull(motor, "motor");
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.velocityConfig = Objects.requireNonNull(velocityConfig, "velocityConfig");
        this.velocityController = velocityConfig.controller();
    }

    /** A motor with the given limiter, cache, and a default (all-zero-gain) velocity config. */
    public MotorEx(DcMotorEx motor, Limiter limiter, PowerCache cache) {
        this(motor, limiter, cache, new VelocityConfig());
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
     * config between motors freely; each gets its own limiter), a default
     * {@link PowerCache}, and the given velocity config.
     */
    public MotorEx(DcMotorEx motor, LimiterConfig config, VelocityConfig velocityConfig) {
        this(motor, Objects.requireNonNull(config, "config").limiter(),
                new PowerCache(), velocityConfig);
    }

    /**
     * A motor with its own limiter built from {@code config} (share the
     * config between motors freely; each gets its own limiter) and a
     * default {@link PowerCache}.
     */
    public MotorEx(DcMotorEx motor, LimiterConfig config) {
        this(motor, Objects.requireNonNull(config, "config").limiter());
    }

    /** A motor with default limiting/caching and the given velocity config. */
    public MotorEx(DcMotorEx motor, VelocityConfig velocityConfig) {
        this(motor, new LimiterConfig(), velocityConfig);
    }

    /** A motor with default limiting (unlimited rate, power in [-1, 1]) and caching. */
    public MotorEx(DcMotorEx motor) {
        this(motor, new LimiterConfig());
    }

    // ------------------------- Modes -------------------------

    /** The active mode. Starts as {@link MotorModes#POWER}. */
    public MotorMode getMode() {
        return mode;
    }

    /** The active mode's name, e.g. {@code "POWER"}, {@code "VELOCITY"}, or a custom name. */
    public String getModeName() {
        return mode.name();
    }

    public boolean isPowerMode() {
        return mode == MotorModes.POWER;
    }

    public boolean isVelocityMode() {
        return mode == MotorModes.VELOCITY;
    }

    /**
     * Switches mode. Re-selecting the active mode is a no-op (no hooks, no
     * controller reset), so calling {@link #setVelocity} every loop does
     * not disturb the loop. On a real switch the old mode's
     * {@code onExit} fires, then the new mode's {@code onEnter} (entering
     * VELOCITY also resets the velocity controller). Targets, limiter,
     * and cache are preserved.
     */
    public void setMode(MotorMode newMode) {
        Objects.requireNonNull(newMode, "mode");
        if (newMode == mode) {
            return;
        }
        mode.onExit(this);
        mode = newMode;
        newMode.onEnter(this);
    }

    /**
     * Switches to the mode registered under {@code name}: this motor's own
     * registrations first, then the global {@link MotorModes} registry
     * (which includes {@code "POWER"} and {@code "VELOCITY"}).
     *
     * @throws IllegalArgumentException if no mode has that name
     */
    public void setMode(String name) {
        Objects.requireNonNull(name, "name");
        MotorMode registered = customModes.get(name);
        setMode(registered != null ? registered : MotorModes.get(name));
    }

    /**
     * Registers a custom mode on this motor only (for stateful modes, or
     * to shadow a global custom name here). {@code "POWER"} and
     * {@code "VELOCITY"} cannot be registered over. Returns the mode.
     */
    public MotorMode registerMode(String name, MotorMode customMode) {
        MotorModes.checkRegistrable(name);
        Objects.requireNonNull(customMode, "mode");
        customModes.put(name, customMode);
        return customMode;
    }

    // ------------------------- Power mode -------------------------

    /**
     * Sets the wanted power and enters {@link MotorModes#POWER} (leaving
     * velocity or any custom mode). Nothing reaches the motor until
     * {@link #update(double)}.
     */
    public void setPower(double power) {
        setMode(MotorModes.POWER);
        this.targetPower = power;
    }

    /** The power the wrapped motor itself reports ({@code DcMotorEx.getPower()}). */
    public double getPower() {
        return motor.getPower();
    }

    /**
     * The wanted power from the last {@link #setPower(double)} — the
     * <em>target</em>, not what the motor was last told. For that, see
     * {@link #getAppliedPower()}.
     */
    public double getTargetPower() {
        return targetPower;
    }

    // ------------------------- Velocity mode -------------------------

    /**
     * Sets the wanted encoder velocity in ticks/sec and enters
     * {@link MotorModes#VELOCITY} (leaving power or any custom mode).
     * Nothing reaches the motor until {@link #update(double)}, which
     * evaluates the velocity controller against the measured velocity.
     * The target is clamped to the config's {@code maxVelocity} when the
     * loop runs.
     */
    public void setVelocity(double ticksPerSecond) {
        setMode(MotorModes.VELOCITY);
        this.targetVelocity = ticksPerSecond;
    }

    /** {@link #setVelocity(double)} in revolutions per minute of the output shaft. */
    public void setVelocityRpm(double rpm) {
        setVelocity(rpm * ticksPerRev() / 60.0);
    }

    /** The wanted velocity from the last {@link #setVelocity}, ticks/sec. */
    public double getTargetVelocity() {
        return targetVelocity;
    }

    /** The wanted velocity in RPM. See {@link #ticksPerRev()}. */
    public double getTargetVelocityRpm() {
        return targetVelocity * 60.0 / ticksPerRev();
    }

    /** This motor's velocity config. Retuning its gains retunes the loop live. */
    public VelocityConfig getVelocityConfig() {
        return velocityConfig;
    }

    /**
     * Replaces the velocity config and rebuilds the velocity controller
     * from it (fresh integral/derivative state), discarding any controller
     * set with {@link #setVelocityController}.
     */
    public void setVelocityConfig(VelocityConfig config) {
        this.velocityConfig = Objects.requireNonNull(config, "config");
        this.velocityController = config.controller();
    }

    /**
     * This motor's own velocity {@link Controller} (PIDF + SVA feedforward
     * built from the {@link VelocityConfig}, unless replaced). Do not
     * share it with another motor.
     */
    public Controller getVelocityController() {
        return velocityController;
    }

    /**
     * Replaces the velocity controller with any {@link Controller} — a
     * differently composed PIDF/feedforward, a piecewise controller, a
     * lambda. It is evaluated as
     * {@code evaluate(targetVelocity, measuredVelocity, dtSeconds)} and
     * reset on entering VELOCITY. The {@link VelocityConfig} still
     * supplies {@code maxVelocity} and {@code ticksPerRev}.
     */
    public void setVelocityController(Controller controller) {
        this.velocityController = Objects.requireNonNull(controller, "controller");
    }

    // ------------------------- Encoder -------------------------

    /** Encoder position in ticks ({@code DcMotorEx.getCurrentPosition()}). */
    public int getPosition() {
        return motor.getCurrentPosition();
    }

    /** Alias for {@link #getPosition()}, named as on the SDK motor. */
    public int getCurrentPosition() {
        return getPosition();
    }

    /** Measured encoder velocity in ticks/sec ({@code DcMotorEx.getVelocity()}). */
    public double getVelocity() {
        return motor.getVelocity();
    }

    /** Measured encoder velocity in RPM. See {@link #ticksPerRev()}. */
    public double getVelocityRpm() {
        return getVelocity() * 60.0 / ticksPerRev();
    }

    /**
     * Encoder ticks per output-shaft revolution used for RPM conversion:
     * the config's {@code ticksPerRev} if set (&gt; 0), otherwise the
     * motor type's.
     *
     * @throws IllegalStateException if neither source gives a positive
     *         value — set {@code VelocityConfig.ticksPerRev}
     */
    public double ticksPerRev() {
        double configured = velocityConfig.ticksPerRev.get();
        if (Double.isFinite(configured) && configured > 0.0) {
            return configured;
        }
        double fromMotor = motor.getMotorType().getTicksPerRev();
        if (Double.isFinite(fromMotor) && fromMotor > 0.0) {
            return fromMotor;
        }
        throw new IllegalStateException(
                "ticksPerRev is unknown (config=" + configured + ", motor type=" + fromMotor
                        + "); set VelocityConfig.ticksPerRev for RPM conversion");
    }

    // ------------------------- Update / stop -------------------------

    /**
     * The power last actually written to the motor, or NaN if nothing has
     * been written yet (or since {@link #reset()}).
     */
    public double getAppliedPower() {
        return cache.getLastWritten();
    }

    /**
     * Computes the active mode's raw power, pushes it through the limiter,
     * and writes the result to the motor if it differs enough from the
     * last written power. Call once per loop with the loop's dt in
     * seconds; in velocity mode the same dt drives the controller's
     * integral/derivative/feedforward terms.
     *
     * @return whether a power write was actually sent to the motor
     */
    public boolean update(double dtSeconds) {
        double raw = mode.computePower(this, dtSeconds);
        double limited = limiter.limit(raw, dtSeconds);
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
     * Stops the motor by ramping: enters POWER with a zero target (from
     * any mode), so the next {@link #update(double)} calls ramp the
     * applied power down at the limiter's rate. For an immediate stop,
     * see {@link #stopNow()}. To decelerate under velocity control
     * instead, {@code setVelocity(0)}.
     */
    public void stop() {
        setMode(MotorModes.POWER);
        targetPower = 0.0;
        targetVelocity = 0.0;
    }

    /**
     * Stops the motor now: enters POWER, targets and limiter reset to
     * zero, velocity controller reset, and zero is written to the motor
     * immediately, whatever the cache last recorded.
     */
    public void stopNow() {
        setMode(MotorModes.POWER);
        targetPower = 0.0;
        targetVelocity = 0.0;
        velocityController.reset();
        limiter.reset(0.0);
        motor.setPower(0.0);
        cache.recordWritten(0.0);
    }

    /**
     * Resets mode (to POWER), targets, velocity controller, limiter, and
     * cache without writing to the motor. The next {@link #update(double)}
     * writes even if the power is unchanged, because the cache no longer
     * remembers the last write.
     */
    public void reset() {
        setMode(MotorModes.POWER);
        targetPower = 0.0;
        targetVelocity = 0.0;
        velocityController.reset();
        limiter.reset(0.0);
        cache.invalidate();
    }

    /** The wrapped motor, for encoder-reset/SDK-mode/direction setup. */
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
