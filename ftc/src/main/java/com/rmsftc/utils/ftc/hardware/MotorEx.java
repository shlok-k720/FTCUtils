package com.rmsftc.utils.ftc.hardware;

import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.rmsftc.utils.control.Limiter;
import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.control.PowerCache;
import com.rmsftc.utils.control.MotorConfig;
import com.rmsftc.utils.control.PositionController;
import com.rmsftc.utils.control.VelocityController;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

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
 * {@link Controller} — PID + SVA feedforward ({@code kS}/{@code kV}/
 * {@code kA}) from its own {@link VelocityController}
 * ({@link #getVelocityController()}) — at the target against the measured
 * encoder velocity, and the resulting power still goes through the same
 * limiter and cache:
 *
 * <pre>
 * MotorEx shooter = new MotorEx(hardwareMap.get(DcMotorEx.class, "shooter"),
 *         new LimiterConfig(),
 *         new MotorConfig(c -&gt; c.ticksPerRev.set(537.7)),
 *         new VelocityController(c -&gt; {
 *             c.p.set(0.001);
 *             c.kS.set(0.05);
 *             c.kV.set(1.0 / 2800.0);
 *         }));
 * // in the loop:
 * shooter.setVelocityRpm(3000);
 * shooter.update(dtSeconds);
 * double rpm = shooter.getVelocityRpm();
 * </pre>
 *
 * <p><b>Mode switches are clean.</b> {@code setPower} always enters
 * {@link MotorMode#POWER} and {@code setVelocity} always enters
 * {@link MotorMode#VELOCITY}, from whatever mode (including a custom
 * one) was active; {@link #setMode(MotorMode)} / {@link #setMode(String)}
 * switch explicitly. Entering VELOCITY resets the controller (no stale
 * integral/derivative), the old mode's {@code onExit} and the new mode's
 * {@code onEnter} fire once, and the limiter/cache are left alone so the
 * applied power stays continuous across the switch. Custom modes
 * register globally ({@link MotorModes#register}) or per motor
 * ({@link #registerMode(String, MotorMode)}).
 *
 * <p><b>One limiter, cache, and controller per motor.</b> All are
 * stateful ("what was this motor last told, and how far may it move
 * this step"), so never share those instances between motors — the
 * second motor's writes would be suppressed or rate-limited against
 * the first motor's state. The controllers enforce this: this motor
 * claims its {@link VelocityController} and {@link PositionController},
 * and handing either to a second actuator throws (use {@code copy()}
 * for the same gains). Sharing a {@link LimiterConfig} or
 * {@link MotorConfig} is fine and intended — stateless facts: each
 * motor builds its own limiter from the former, and retuning a config
 * retunes every motor using it.
 *
 * <p><b>Units:</b> position is encoder ticks
 * ({@link PositionUnit#ticks(double)}), velocity ticks/sec; the typed
 * {@code Actuator} overloads convert degrees/revolutions/RPM/etc.
 * through {@link #ticksPerRev()} and throw if that is unknown.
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
public class MotorEx implements Actuator {
    private final DcMotorEx motor;
    private final Limiter limiter;
    private final PowerCache cache;
    private final Map<String, MotorMode> customModes = new LinkedHashMap<>();
    private MotorConfig motorConfig;
    private final VelocityController velocityController;
    private final PositionController positionController;
    private double targetPosition = 0.0;
    private double minPosition = Double.NEGATIVE_INFINITY;
    private double maxPosition = Double.POSITIVE_INFINITY;
    private MotorMode mode = MotorMode.POWER;
    private double targetPower = 0.0;
    private double targetVelocity = 0.0;

    /**
     * Primary constructor. The limiter, cache, and velocity controller
     * become this motor's own; do not share any of them with another
     * motor. The {@code motorConfig} (ticksPerRev/maxVelocity) may be
     * shared freely.
     */
    public MotorEx(DcMotorEx motor, Limiter limiter, PowerCache cache,
                   MotorConfig motorConfig, VelocityController velocityController) {
        this(motor, limiter, cache, motorConfig, velocityController, new PositionController());
    }

    /** Primary constructor with both of this motor's own controllers. */
    public MotorEx(DcMotorEx motor, Limiter limiter, PowerCache cache,
                   MotorConfig motorConfig, VelocityController velocityController,
                   PositionController positionController) {
        // Fail here, where the wiring mistake is, not as an NPE in
        // update() loops later.
        this.motor = Objects.requireNonNull(motor, "motor");
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.motorConfig = Objects.requireNonNull(motorConfig, "motorConfig");
        this.velocityController = Objects.requireNonNull(velocityController, "velocityController")
                .claimOwnership(this);
        this.positionController = Objects.requireNonNull(positionController, "positionController")
                .claimOwnership(this);
    }

    /** A motor with the given limiter/cache/config and a default (all-zero-gain) velocity controller. */
    public MotorEx(DcMotorEx motor, Limiter limiter, PowerCache cache, MotorConfig motorConfig) {
        this(motor, limiter, cache, motorConfig, new VelocityController());
    }

    /** A motor with the given limiter, cache, and velocity controller, and a default motor config. */
    public MotorEx(DcMotorEx motor, Limiter limiter, PowerCache cache,
                   VelocityController velocityController) {
        this(motor, limiter, cache, new MotorConfig(), velocityController);
    }

    /** A motor with the given limiter/cache and default motor config + velocity controller. */
    public MotorEx(DcMotorEx motor, Limiter limiter, PowerCache cache) {
        this(motor, limiter, cache, new MotorConfig());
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
     * {@link PowerCache}, the given motor config, and the given velocity
     * controller (this motor's own — do not share it).
     */
    public MotorEx(DcMotorEx motor, LimiterConfig config, MotorConfig motorConfig,
                   VelocityController velocityController) {
        this(motor, Objects.requireNonNull(config, "config").limiter(),
                new PowerCache(), motorConfig, velocityController);
    }

    /** As above, with a default (all-zero-gain) velocity controller. */
    public MotorEx(DcMotorEx motor, LimiterConfig config, MotorConfig motorConfig) {
        this(motor, config, motorConfig, new VelocityController());
    }

    /** As above, with a default motor config. */
    public MotorEx(DcMotorEx motor, LimiterConfig config, VelocityController velocityController) {
        this(motor, config, new MotorConfig(), velocityController);
    }

    /**
     * A motor with its own limiter built from {@code config} (share the
     * config between motors freely; each gets its own limiter) and a
     * default {@link PowerCache}.
     */
    public MotorEx(DcMotorEx motor, LimiterConfig config) {
        this(motor, Objects.requireNonNull(config, "config").limiter());
    }

    /** A motor with default limiting/caching, the given motor config and velocity controller. */
    public MotorEx(DcMotorEx motor, MotorConfig motorConfig, VelocityController velocityController) {
        this(motor, new LimiterConfig(), motorConfig, velocityController);
    }

    /** A motor with default limiting/caching and the given motor config. */
    public MotorEx(DcMotorEx motor, MotorConfig motorConfig) {
        this(motor, new LimiterConfig(), motorConfig);
    }

    /** A motor with default limiting/caching and the given velocity controller. */
    public MotorEx(DcMotorEx motor, VelocityController velocityController) {
        this(motor, new LimiterConfig(), velocityController);
    }

    /** A motor with default limiting (unlimited rate, power in [-1, 1]) and caching. */
    public MotorEx(DcMotorEx motor) {
        this(motor, new LimiterConfig());
    }

    // ------------------------- Modes -------------------------

    /** The active mode. Starts as {@link MotorMode#POWER}. */
    public MotorMode getMode() {
        return mode;
    }

    /** The active mode's name, e.g. {@code "POWER"}, {@code "VELOCITY"}, or a custom name. */
    @Override public String getModeName() {
        return mode.name();
    }

    public boolean isPowerMode() {
        return mode == MotorMode.POWER;
    }

    public boolean isVelocityMode() {
        return mode == MotorMode.VELOCITY;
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
     * Sets the wanted power and enters {@link MotorMode#POWER} (leaving
     * velocity or any custom mode). Nothing reaches the motor until
     * {@link #update(double)}.
     */
    @Override public void setPower(double power) {
        setMode(MotorMode.POWER);
        this.targetPower = power;
    }

    /** The power the wrapped motor itself reports ({@code DcMotorEx.getPower()}). */
    @Override public double getPower() {
        return motor.getPower();
    }

    /**
     * The wanted power from the last {@link #setPower(double)} — the
     * <em>target</em>, not what the motor was last told. For that, see
     * {@link #getAppliedPower()}.
     */
    @Override public double getTargetPower() {
        return targetPower;
    }

    // ------------------------- Velocity mode -------------------------

    /**
     * Sets the wanted encoder velocity in ticks/sec and enters
     * {@link MotorMode#VELOCITY} (leaving power or any custom mode).
     * Nothing reaches the motor until {@link #update(double)}, which
     * evaluates the velocity controller against the measured velocity.
     * The target is clamped to the {@link MotorConfig} {@code maxVelocity} when the
     * loop runs.
     */
    @Override public void setVelocity(double ticksPerSecond) {
        setMode(MotorMode.VELOCITY);
        this.targetVelocity = ticksPerSecond;
    }

    /** {@link #setVelocity(double)} in revolutions per minute of the output shaft. */
    public void setVelocityRpm(double rpm) {
        setVelocity(rpm * ticksPerRev() / 60.0);
    }

    /** The wanted velocity from the last {@link #setVelocity}, ticks/sec. */
    @Override public double getTargetVelocity() {
        return targetVelocity;
    }

    /** The wanted velocity in RPM. See {@link #ticksPerRev()}. */
    public double getTargetVelocityRpm() {
        return targetVelocity * 60.0 / ticksPerRev();
    }

    /** This motor's motor config (ticksPerRev/maxVelocity). May be shared with other motors. */
    public MotorConfig getMotorConfig() {
        return motorConfig;
    }

    /**
     * Replaces the motor config. The velocity controller is untouched —
     * gains live on the controller, not the config.
     */
    public void setMotorConfig(MotorConfig config) {
        this.motorConfig = Objects.requireNonNull(config, "config");
    }

    /** This motor's own velocity controller; configure gains on it directly. */
    @Override public VelocityController getVelocityController() {
        return velocityController;
    }


    // ------------------------- Position mode -------------------------

    /**
     * Sets wanted encoder position in ticks and enters
     * {@link MotorMode#POSITION}: each update evaluates the position
     * controller against the encoder. Target clamped to position limits.
     */
    @Override public void setPosition(double ticks) {
        setMode(MotorMode.POSITION);
        this.targetPosition = ticks;
    }

    /** {@link #setPosition(double)} in output-shaft revolutions. */
    public void setPositionRevolutions(double revolutions) {
        setPosition(revolutions * ticksPerRev());
    }

    /** Clamped target ticks (see {@link Actuator#getTargetPosition()}). */
    @Override public double getTargetPosition() { return clampPositionTarget(targetPosition); }

    @Override public PositionUnit getPositionUnit() {
        return PositionUnit.ticks(ticksPerRev());
    }

    @Override public VelocityUnit getVelocityUnit() {
        return VelocityUnit.ticksPerSecond(ticksPerRev());
    }

    public boolean isPositionMode() { return mode == MotorMode.POSITION; }

    /** This motor's own position controller; configure gains/gravity on it directly. */
    @Override public PositionController getPositionController() { return positionController; }

    @Override public void setDirection(Direction direction) {
        motor.setDirection(Objects.requireNonNull(direction, "direction").toMotor());
    }

    @Override public Direction getDirection() {
        return Direction.fromMotor(motor.getDirection());
    }

    @Override public void setPositionLimits(double minTicks, double maxTicks) {
        if (!(minTicks <= maxTicks)) throw new IllegalArgumentException("min must be <= max");
        this.minPosition = minTicks;
        this.maxPosition = maxTicks;
    }

    @Override public double getPositionLimitMin() { return minPosition; }

    @Override public double getPositionLimitMax() { return maxPosition; }

    double clampPositionTarget(double ticks) {
        return Math.max(minPosition, Math.min(maxPosition, ticks));
    }

    /** Resets encoder to zero (STOP_AND_RESET_ENCODER, back to RUN_WITHOUT_ENCODER). */
    public void resetEncoder() {
        motor.setMode(com.qualcomm.robotcore.hardware.DcMotor.RunMode.STOP_AND_RESET_ENCODER);
        motor.setMode(com.qualcomm.robotcore.hardware.DcMotor.RunMode.RUN_WITHOUT_ENCODER);
    }

    // ------------------------- Encoder -------------------------

    /** Encoder position in ticks ({@code DcMotorEx.getCurrentPosition()}). */
    @Override public double getPosition() {
        return motor.getCurrentPosition();
    }

    /** Encoder position in ticks as an int, named as on the SDK motor. */
    public int getCurrentPosition() {
        return motor.getCurrentPosition();
    }

    /** Measured encoder velocity in ticks/sec ({@code DcMotorEx.getVelocity()}). */
    @Override public double getVelocity() {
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
     *         value — set {@code MotorConfig.ticksPerRev}
     */
    public double ticksPerRev() {
        double configured = motorConfig.ticksPerRev.get();
        if (Double.isFinite(configured) && configured > 0.0) {
            return configured;
        }
        double fromMotor = motor.getMotorType().getTicksPerRev();
        if (Double.isFinite(fromMotor) && fromMotor > 0.0) {
            return fromMotor;
        }
        throw new IllegalStateException(
                "ticksPerRev is unknown (config=" + configured + ", motor type=" + fromMotor
                        + "); set MotorConfig.ticksPerRev for RPM conversion");
    }

    // ------------------------- Update / stop -------------------------

    /**
     * The power last actually written to the motor, or NaN if nothing has
     * been written yet (or since {@link #reset()}).
     */
    @Override public double getAppliedPower() {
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
    @Override public boolean update(double dtSeconds) {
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
    @Override public void stop() {
        setMode(MotorMode.POWER);
        targetPower = 0.0;
        targetVelocity = 0.0;
        targetPosition = getPosition();
    }

    /**
     * Stops the motor now: enters POWER, targets and limiter reset to
     * zero, velocity controller reset, and zero is written to the motor
     * immediately, whatever the cache last recorded.
     */
    @Override public void stopNow() {
        setMode(MotorMode.POWER);
        targetPower = 0.0;
        targetVelocity = 0.0;
        targetPosition = getPosition();
        velocityController.reset();
        positionController.reset();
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
    @Override public void reset() {
        setMode(MotorMode.POWER);
        targetPower = 0.0;
        targetVelocity = 0.0;
        targetPosition = getPosition();
        velocityController.reset();
        positionController.reset();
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
