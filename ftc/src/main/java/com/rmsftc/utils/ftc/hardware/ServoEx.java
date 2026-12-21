package com.rmsftc.utils.ftc.hardware;

import com.qualcomm.robotcore.hardware.CRServo;
import com.qualcomm.robotcore.hardware.Servo;
import com.rmsftc.utils.control.Limiter;
import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.control.PositionController;
import com.rmsftc.utils.control.VelocityController;
import com.rmsftc.utils.control.PowerCache;
import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * A servo plus the wrapping robot loops usually add: a
 * {@link ServoMode} (standard position, continuous power, closed-loop
 * position, or custom), a {@link Limiter} (rate/output limits — smooth
 * servo motion instead of snapping), and a write cache (skip unchanged
 * commands). Implements {@link Actuator}, so a mechanism can hold a
 * motor or a servo through the same interface.
 *
 * <pre>
 * // Standard servo: position 0..1 (or degrees)
 * ServoEx claw = new ServoEx(hardwareMap.get(Servo.class, "claw"));
 * claw.setAngleRange(0, 270);
 * claw.setPositionDegrees(90);
 * // in the loop:
 * claw.update(dtSeconds);
 *
 * // Continuous servo: power -1..1, closed-loop position with an encoder
 * ServoEx intake = new ServoEx(hardwareMap.get(CRServo.class, "intake"));
 * intake.setPositionSensor(() -&gt; encoder.getCurrentPosition());
 * intake.getPositionController().p.set(0.01);
 * intake.setPosition(500);   // encoder ticks
 * intake.update(dtSeconds);
 * </pre>
 *
 * <p>Mode switches are clean like {@link MotorEx}: {@code setPosition}
 * enters STANDARD on a standard servo (POSITION on a continuous one;
 * {@link #setPositionClosedLoop} for closed-loop on a standard servo),
 * {@code setPower} / {@code setVelocity} enter CONTINUOUS/VELOCITY on
 * a continuous servo. A standard servo has no power or velocity mode —
 * {@code setPower} and {@code setVelocity} on one both throw; a
 * continuous servo has no built-in position — {@code setPosition}
 * without a sensor throws. Velocity on a continuous servo is
 * closed-loop with a position sensor, open-loop power without one.
 *
 * <p><b>Units.</b> Standard servo: {@code double} position is the 0..1
 * fraction ({@link PositionUnit#servoFraction(double)}); typed
 * {@code setPosition(PositionUnit.DEGREE.of(90))} converts through
 * {@link #setAngleRange} including its offset. Closed-loop POSITION
 * (either kind) works in the sensor's units, declared with
 * {@link #setPositionSensor(DoubleSupplier, PositionUnit)}; on a
 * standard servo the position controller's output there is a
 * correction in servo-fraction units added to the commanded fraction
 * — tune its gains in fraction-per-sensor-unit, not power.
 *
 * <p>One limiter/cache/controller per servo; the controllers are
 * claimed by this servo and a second claim throws ({@code copy()} for
 * the same gains). Not thread-safe: drive from the OpMode loop thread.
 */
public class ServoEx implements Actuator {
    private final Servo servo;       // null when continuous
    private final CRServo crServo;   // null when standard
    private final Limiter limiter;
    private final PowerCache cache;
    private final Map<String, ServoMode> customModes = new LinkedHashMap<>();

    private ServoMode mode;
    private double targetPower = 0.0;
    private double targetPosition = 0.0;
    // Standard-servo fraction range (STANDARD mode) and closed-loop
    // position limits (POSITION/continuous, sensor units) are separate:
    // a 0..1 fraction range must never clamp a sensor-unit target.
    private double minRange = 0.0;
    private double maxRange = 1.0;
    private double minLimit = Double.NEGATIVE_INFINITY;
    private double maxLimit = Double.POSITIVE_INFINITY;
    private double minAngleDegrees = 0.0;
    private double maxAngleDegrees = 180.0;
    private final PositionController positionController;
    private final VelocityController velocityController = new VelocityController();
    private double targetVelocity = 0.0;
    private DoubleSupplier positionSensor = null;
    private PositionUnit sensorPositionUnit = PositionUnit.RAW;
    private VelocityUnit sensorVelocityUnit = VelocityUnit.RAW_PER_SECOND;
    private double lastMeasuredPosition = 0.0;
    private double lastMeasuredVelocity = 0.0;

    public ServoEx(Servo servo, Limiter limiter, PowerCache cache) {
        this(servo, limiter, cache, new PositionController());
    }

    public ServoEx(Servo servo, Limiter limiter, PowerCache cache,
                   PositionController positionController) {
        this.positionController = Objects.requireNonNull(positionController, "positionController")
                .claimOwnership(this);
        this.velocityController.claimOwnership(this);
        this.servo = Objects.requireNonNull(servo, "servo");
        this.crServo = null;
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.mode = ServoMode.STANDARD;
    }

    public ServoEx(CRServo crServo, Limiter limiter, PowerCache cache) {
        this(crServo, limiter, cache, new PositionController());
    }

    public ServoEx(CRServo crServo, Limiter limiter, PowerCache cache,
                   PositionController positionController) {
        this.positionController = Objects.requireNonNull(positionController, "positionController")
                .claimOwnership(this);
        this.velocityController.claimOwnership(this);
        this.servo = null;
        this.crServo = Objects.requireNonNull(crServo, "crServo");
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.mode = ServoMode.CONTINUOUS;
        this.minRange = Double.NEGATIVE_INFINITY;
        this.maxRange = Double.POSITIVE_INFINITY;
    }

    public ServoEx(Servo servo, LimiterConfig config) {
        this(servo, Objects.requireNonNull(config, "config").limiter(), new PowerCache());
    }

    public ServoEx(CRServo crServo, LimiterConfig config) {
        this(crServo, Objects.requireNonNull(config, "config").limiter(), new PowerCache());
    }

    public ServoEx(Servo servo) { this(servo, new LimiterConfig()); }

    public ServoEx(CRServo crServo) { this(crServo, new LimiterConfig()); }

    public boolean isContinuous() { return crServo != null; }

    public boolean isStandard() { return servo != null; }

    /** Wrapped standard servo, or null if continuous. */
    public Servo getServo() { return servo; }

    /** Wrapped continuous servo, or null if standard. */
    public CRServo getCrServo() { return crServo; }

    // ---- Modes ----
    public ServoMode getMode() { return mode; }

    @Override public String getModeName() { return mode.name(); }

    public boolean isStandardMode() { return mode == ServoMode.STANDARD; }

    public boolean isContinuousMode() { return mode == ServoMode.CONTINUOUS; }

    public boolean isPositionMode() { return mode == ServoMode.POSITION; }

    public void setMode(ServoMode newMode) {
        Objects.requireNonNull(newMode, "mode");
        if (newMode == mode) return;
        mode.onExit(this);
        mode = newMode;
        newMode.onEnter(this);
    }

    public void setMode(String name) {
        Objects.requireNonNull(name, "name");
        ServoMode registered = customModes.get(name);
        setMode(registered != null ? registered : ServoModes.get(name));
    }

    public ServoMode registerMode(String name, ServoMode customMode) {
        ServoModes.checkRegistrable(name);
        Objects.requireNonNull(customMode, "mode");
        customModes.put(name, customMode);
        return customMode;
    }

    // ---- Configuration ----
    /**
     * Usable range. On a standard servo this is the 0..1 fraction
     * range for STANDARD mode (validated — degrees or ticks here are
     * a unit mix-up) and does not touch closed-loop position limits;
     * on a continuous servo it sets the sensor-unit position limits.
     */
    public void setRange(double min, double max) {
        if (!(min < max)) throw new IllegalArgumentException("min must be < max");
        if (isStandard()) {
            if (min < 0.0 || max > 1.0) {
                throw new IllegalArgumentException(
                        "standard servo range is a 0..1 fraction, got [" + min + ", " + max + "]");
            }
            this.minRange = min;
            this.maxRange = max;
        } else {
            this.minLimit = min;
            this.maxLimit = max;
        }
    }

    /** Angle range mapped onto position 0..1, for {@link #setPositionDegrees}. */
    public void setAngleRange(double minDegrees, double maxDegrees) {
        if (minDegrees == maxDegrees) throw new IllegalArgumentException("angle range is empty");
        this.minAngleDegrees = minDegrees;
        this.maxAngleDegrees = maxDegrees;
    }

    @Override public void setDirection(Direction direction) {
        Objects.requireNonNull(direction, "direction");
        if (isStandard()) servo.setDirection(direction.toServo());
        else crServo.setDirection(direction.toMotor());
    }

    @Override public Direction getDirection() {
        return isStandard() ? Direction.fromServo(servo.getDirection())
                : Direction.fromMotor(crServo.getDirection());
    }

    /**
     * External position feedback (encoder ticks, potentiometer, ...).
     * Required for closed-loop position on a continuous servo; optional
     * feedback on a standard servo. Units become this servo's position
     * units for {@code setPosition}/{@code getPosition} in POSITION mode.
     */
    public void setPositionSensor(DoubleSupplier sensor) {
        setPositionSensor(sensor, PositionUnit.RAW);
    }

    /**
     * As {@link #setPositionSensor(DoubleSupplier)}, declaring the
     * sensor's position unit (e.g. {@code PositionUnit.ticks(560)} or
     * {@code PositionUnit.DEGREE}) so typed position/velocity calls
     * convert correctly. Velocity unit is the same unit per second.
     */
    public void setPositionSensor(DoubleSupplier sensor, PositionUnit unit) {
        Objects.requireNonNull(unit, "unit");
        setPositionSensor(sensor, unit, unit.perSecond());
    }

    /** As above, with an explicit velocity unit for the sensor. */
    public void setPositionSensor(DoubleSupplier sensor, PositionUnit positionUnit,
                                  VelocityUnit velocityUnit) {
        this.positionSensor = sensor;
        this.sensorPositionUnit = Objects.requireNonNull(positionUnit, "positionUnit");
        this.sensorVelocityUnit = Objects.requireNonNull(velocityUnit, "velocityUnit");
    }

    // ---- Actuator: power / velocity ----
    @Override public void setPower(double power) {
        if (isStandard()) {
            throw new UnsupportedOperationException(
                    "standard servo has no power mode; use setPosition");
        }
        setMode(ServoMode.CONTINUOUS);
        this.targetPower = power;
    }

    @Override public double getPower() {
        return isContinuous() ? crServo.getPower() : 0.0;
    }

    @Override public double getTargetPower() { return targetPower; }

    @Override public double getAppliedPower() { return cache.getLastWritten(); }

    /**
     * Continuous with a position sensor: closed-loop velocity through
     * {@link #getVelocityController()} (sensor units/sec). Continuous
     * without a sensor: open-loop power (-1..1). Standard servo:
     * throws {@link UnsupportedOperationException} — it has no
     * velocity mode, exactly as {@link #setPower} throws; use
     * {@link #setPosition}. Direct {@link #setPower} always leaves
     * velocity mode.
     */
    @Override public void setVelocity(double velocity) {
        if (isStandard()) {
            throw new UnsupportedOperationException(
                    "standard servo has no velocity mode; use setPosition");
        }
        this.targetVelocity = velocity;
        if (positionSensor != null) {
            setMode(ServoMode.VELOCITY);
        } else {
            setPower(velocity);
        }
    }

    @Override public void setVelocity(NumericalValue<VelocityUnit> velocity) {
        Objects.requireNonNull(velocity, "velocity");
        if (isStandard()) {
            throw new UnsupportedOperationException(
                    "standard servo has no velocity mode; use setPosition");
        }
        if (positionSensor == null && !VelocityUnit.POWER.equals(velocity.getUnit())) {
            throw new UnsupportedOperationException(
                    "continuous servo without a position sensor is commanded in power; "
                            + "setVelocity(VelocityUnit.POWER.of(...)) or add a sensor "
                            + "for closed-loop velocity in " + velocity.getUnit());
        }
        setVelocity(velocity.convertTo(getVelocityUnit()).getValue());
    }

    @Override public double getVelocity() {
        // With a sensor: measured sensor velocity. Without: open-loop power.
        if (positionSensor != null) return lastMeasuredVelocity;
        return isContinuous() ? crServo.getPower() : lastMeasuredVelocity;
    }

    @Override public double getTargetVelocity() { return targetVelocity; }

    // ---- Actuator: position ----
    /**
     * Standard: go to position 0..1 (clamped to range). Continuous:
     * closed-loop to the sensor position (sensor required).
     */
    @Override public void setPosition(double position) {
        this.targetPosition = position;
        if (isContinuous()) {
            if (positionSensor == null) {
                throw new UnsupportedOperationException(
                        "continuous servo position needs setPositionSensor(...) first");
            }
            setMode(ServoMode.POSITION);
        } else {
            setMode(ServoMode.STANDARD);
        }
    }

    /** Closed-loop position even on a standard servo (needs a sensor). */
    public void setPositionClosedLoop(double position) {
        if (positionSensor == null) {
            throw new UnsupportedOperationException(
                    "closed-loop position needs setPositionSensor(...) first");
        }
        this.targetPosition = position;
        setMode(ServoMode.POSITION);
    }

    /** Standard servo only: go to an angle in the {@link #setAngleRange} mapping. */
    public void setPositionDegrees(double degrees) {
        if (isContinuous()) {
            throw new UnsupportedOperationException(
                    "continuous servo has no angle range; use setPosition in sensor units");
        }
        double fraction = (degrees - minAngleDegrees) / (maxAngleDegrees - minAngleDegrees);
        setPosition(fraction);
    }

    /** Standard servo only: commanded angle from the hardware fraction. */
    public double getPositionDegrees() {
        if (isContinuous()) {
            throw new UnsupportedOperationException(
                    "continuous servo has no angle range; use getPosition in sensor units");
        }
        return minAngleDegrees + servo.getPosition() * (maxAngleDegrees - minAngleDegrees);
    }

    /** Hardware fraction 0..1 (standard servo), never sensor units. */
    double hardwarePosition() {
        return servo.getPosition();
    }

    @Override public double getPosition() {
        if (positionSensor != null && mode == ServoMode.POSITION) {
            return positionSensor.getAsDouble();
        }
        if (isStandard()) return servo.getPosition();
        if (positionSensor != null) return positionSensor.getAsDouble();
        return lastMeasuredPosition;
    }

    /** Clamped target (see {@link Actuator#getTargetPosition()}). */
    @Override public double getTargetPosition() { return clampPositionTarget(targetPosition); }

    /**
     * Unit of the {@code double} position methods in the current mode:
     * servo fraction (standard, STANDARD), otherwise the sensor unit.
     */
    @Override public PositionUnit getPositionUnit() {
        if (isStandard() && mode != ServoMode.POSITION) {
            return PositionUnit.servoFraction(
                    Math.abs(maxAngleDegrees - minAngleDegrees) / 360.0);
        }
        return sensorPositionUnit;
    }

    @Override public VelocityUnit getVelocityUnit() {
        if (positionSensor != null) return sensorVelocityUnit;
        if (isContinuous()) return VelocityUnit.POWER;
        return VelocityUnit.of("servoFraction/s",
                360.0 / Math.abs(maxAngleDegrees - minAngleDegrees));
    }

    /**
     * Typed position: standard servo converts through degrees (angle
     * range offset included) into STANDARD mode; continuous converts
     * into sensor units. For closed-loop on a standard servo use
     * {@link #setPositionClosedLoop(NumericalValue)}.
     */
    @Override public void setPosition(NumericalValue<PositionUnit> position) {
        Objects.requireNonNull(position, "position");
        if (isStandard()) {
            setPositionDegrees(position.convertTo(PositionUnit.DEGREE).getValue());
        } else {
            setPosition(position.convertTo(sensorPositionUnit).getValue());
        }
    }

    /** Typed closed-loop position target, in any position unit. */
    public void setPositionClosedLoop(NumericalValue<PositionUnit> position) {
        Objects.requireNonNull(position, "position");
        setPositionClosedLoop(position.convertTo(sensorPositionUnit).getValue());
    }

    @Override public NumericalValue<PositionUnit> getPositionValue() {
        if (isStandard() && mode != ServoMode.POSITION) {
            return PositionUnit.DEGREE.of(getPositionDegrees());
        }
        return sensorPositionUnit.of(getPosition());
    }

    @Override public NumericalValue<PositionUnit> getTargetPositionValue() {
        if (isStandard() && mode != ServoMode.POSITION) {
            return PositionUnit.DEGREE.of(minAngleDegrees
                    + getTargetPosition() * (maxAngleDegrees - minAngleDegrees));
        }
        return sensorPositionUnit.of(getTargetPosition());
    }

    @Override public boolean atTarget(NumericalValue<PositionUnit> tolerance) {
        Objects.requireNonNull(tolerance, "tolerance");
        if (isStandard() && mode != ServoMode.POSITION) {
            double degrees = Math.abs(tolerance.convertTo(PositionUnit.DEGREE).getValue());
            return atTarget(degrees / Math.abs(maxAngleDegrees - minAngleDegrees));
        }
        return atTarget(Math.abs(tolerance.convertTo(sensorPositionUnit).getValue()));
    }

    @Override public void setPositionLimits(NumericalValue<PositionUnit> min,
                                            NumericalValue<PositionUnit> max) {
        Objects.requireNonNull(min, "min");
        Objects.requireNonNull(max, "max");
        if (isStandard() && mode != ServoMode.POSITION) {
            double span = maxAngleDegrees - minAngleDegrees;
            setPositionLimits(
                    (min.convertTo(PositionUnit.DEGREE).getValue() - minAngleDegrees) / span,
                    (max.convertTo(PositionUnit.DEGREE).getValue() - minAngleDegrees) / span);
        } else {
            setPositionLimits(min.convertTo(sensorPositionUnit).getValue(),
                    max.convertTo(sensorPositionUnit).getValue());
        }
    }

    /** This servo's own position controller; configure gains/gravity on it directly. */
    @Override public PositionController getPositionController() { return positionController; }

    /** This servo's own velocity controller; configure gains on it directly. */
    @Override public VelocityController getVelocityController() { return velocityController; }

    /**
     * Position limits in the current position units: standard servo in
     * STANDARD mode sets the 0..1 fraction range; POSITION/continuous
     * sets sensor-unit limits. The two are stored separately, so
     * switching modes never reinterprets one as the other.
     */
    @Override public void setPositionLimits(double min, double max) {
        if (!(min <= max)) throw new IllegalArgumentException("min must be <= max");
        if (isStandard() && mode != ServoMode.POSITION) {
            if (min < 0.0 || max > 1.0) {
                throw new IllegalArgumentException(
                        "standard servo limits are a 0..1 fraction, got [" + min + ", " + max + "]");
            }
            this.minRange = min;
            this.maxRange = max;
        } else {
            this.minLimit = min;
            this.maxLimit = max;
        }
    }

    @Override public double getPositionLimitMin() {
        return isStandard() && mode != ServoMode.POSITION ? minRange : minLimit;
    }

    @Override public double getPositionLimitMax() {
        return isStandard() && mode != ServoMode.POSITION ? maxRange : maxLimit;
    }

    double clampPositionTarget(double position) {
        return Math.max(getPositionLimitMin(),
                Math.min(getPositionLimitMax(), position));
    }

    // ---- Loop ----
    @Override public boolean update(double dtSeconds) {
        double measured = getPosition();
        if (dtSeconds > 0 && Double.isFinite(dtSeconds)) {
            lastMeasuredVelocity = (measured - lastMeasuredPosition) / dtSeconds;
        }
        lastMeasuredPosition = measured;

        double raw = mode.compute(this, dtSeconds);
        // Hardware write is always a 0..1 fraction on a standard servo,
        // whatever units the mode computed in (POSITION limits are
        // sensor units and must not clamp the fraction).
        if (isStandard() && Double.isFinite(raw)) {
            raw = Math.max(0.0, Math.min(1.0, raw));
        }
        double limited = limiter.limit(raw, dtSeconds);
        if (!cache.shouldWrite(limited)) return false;
        if (isStandard()) {
            servo.setPosition(limited);
        } else {
            crServo.setPower(Math.max(-1.0, Math.min(1.0, limited)));
        }
        cache.recordWritten(limited);
        return true;
    }

    /** Re-sends the limiter's current output, bypassing the cache. */
    public boolean flush() {
        double current = limiter.get();
        if (!Double.isFinite(current)) return false;
        if (isStandard()) servo.setPosition(Math.max(0.0, Math.min(1.0, current)));
        else crServo.setPower(Math.max(-1.0, Math.min(1.0, current)));
        cache.recordWritten(current);
        return true;
    }

    /**
     * Like {@link MotorEx#stop()}: power/velocity targets zero, position
     * target = current position, leave POSITION/VELOCITY. A standard
     * servo holds its current commanded fraction in STANDARD mode
     * (following updates ramp the limiter to it); a continuous servo
     * ramps power to zero.
     */
    @Override public void stop() {
        targetPower = 0.0;
        targetVelocity = 0.0;
        if (isStandard()) {
            targetPosition = servo.getPosition();
            setMode(ServoMode.STANDARD);
        } else {
            targetPosition = getPosition();
            setMode(ServoMode.CONTINUOUS);
        }
    }

    /**
     * Like {@link MotorEx#stopNow()}: immediate write, controllers and
     * limiter reset. Continuous: zero power now. Standard: re-write
     * the current fraction now (hold — never snap to zero), leaving
     * POSITION so the loop stops driving.
     */
    @Override public void stopNow() {
        targetPower = 0.0;
        targetVelocity = 0.0;
        positionController.reset();
        velocityController.reset();
        if (isContinuous()) {
            targetPosition = getPosition();
            setMode(ServoMode.CONTINUOUS);
            limiter.reset(0.0);
            crServo.setPower(0.0);
            cache.recordWritten(0.0);
        } else {
            double hold = Math.max(0.0, Math.min(1.0, servo.getPosition()));
            targetPosition = hold;
            setMode(ServoMode.STANDARD);
            limiter.reset(hold);
            servo.setPosition(hold);
            cache.recordWritten(hold);
        }
    }

    @Override public void reset() {
        setMode(isContinuous() ? ServoMode.CONTINUOUS : ServoMode.STANDARD);
        targetPower = 0.0;
        targetVelocity = 0.0;
        targetPosition = isStandard() ? servo.getPosition() : getPosition();
        positionController.reset();
        velocityController.reset();
        limiter.reset(isStandard() ? targetPosition : 0.0);
        cache.invalidate();
    }

    public Limiter getLimiter() { return limiter; }

    public PowerCache getCache() { return cache; }
}
