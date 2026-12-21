package com.rmsftc.utils.ftc.hardware;

import com.qualcomm.robotcore.hardware.CRServo;
import com.qualcomm.robotcore.hardware.Servo;
import com.rmsftc.utils.control.Controller;
import com.rmsftc.utils.control.Limiter;
import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.control.PositionController;
import com.rmsftc.utils.control.PowerCache;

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
 * intake.setPositionController(new PositionController(c -&gt; c.p.set(0.01)));
 * intake.setPosition(500);   // encoder ticks
 * intake.update(dtSeconds);
 * </pre>
 *
 * <p>Mode switches are clean like {@link MotorEx}: {@code setPosition}
 * enters STANDARD (or POSITION when a position sensor/controller loop
 * is wanted via {@link #setPositionClosedLoop}), {@code setPower} /
 * {@code setVelocity} enter CONTINUOUS. A standard servo has no power
 * mode — {@code setPower} on one throws; a continuous servo has no
 * built-in position — {@code setPosition} without a sensor throws.
 * Velocity on a continuous servo is open-loop power (no encoder loop
 * unless you add a custom mode).
 *
 * <p>One limiter/cache/position-controller per servo; do not share.
 * Not thread-safe: drive from the OpMode loop thread.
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
    private double minPosition = 0.0;
    private double maxPosition = 1.0;
    private double minAngleDegrees = 0.0;
    private double maxAngleDegrees = 180.0;
    private boolean reversed = false;
    private Controller positionController = new PositionController();
    private DoubleSupplier positionSensor = null;
    private double lastMeasuredPosition = 0.0;
    private double lastMeasuredVelocity = 0.0;

    public ServoEx(Servo servo, Limiter limiter, PowerCache cache) {
        this.servo = Objects.requireNonNull(servo, "servo");
        this.crServo = null;
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.mode = ServoMode.STANDARD;
    }

    public ServoEx(CRServo crServo, Limiter limiter, PowerCache cache) {
        this.servo = null;
        this.crServo = Objects.requireNonNull(crServo, "crServo");
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.mode = ServoMode.CONTINUOUS;
        this.minPosition = Double.NEGATIVE_INFINITY;
        this.maxPosition = Double.POSITIVE_INFINITY;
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
    /** Usable position range (standard: within 0..1; also the position limits). */
    public void setRange(double min, double max) {
        if (!(min < max)) throw new IllegalArgumentException("min must be < max");
        this.minPosition = min;
        this.maxPosition = max;
    }

    /** Angle range mapped onto position 0..1, for {@link #setPositionDegrees}. */
    public void setAngleRange(double minDegrees, double maxDegrees) {
        if (minDegrees == maxDegrees) throw new IllegalArgumentException("angle range is empty");
        this.minAngleDegrees = minDegrees;
        this.maxAngleDegrees = maxDegrees;
    }

    public void setReversed(boolean reversed) { this.reversed = reversed; }

    public boolean isReversed() { return reversed; }

    /**
     * External position feedback (encoder ticks, potentiometer, ...).
     * Required for closed-loop position on a continuous servo; optional
     * feedback on a standard servo. Units become this servo's position
     * units for {@code setPosition}/{@code getPosition} in POSITION mode.
     */
    public void setPositionSensor(DoubleSupplier sensor) {
        this.positionSensor = sensor;
    }

    // ---- Actuator: power / velocity ----
    @Override public void setPower(double power) {
        if (isStandard()) {
            throw new UnsupportedOperationException(
                    "standard servo has no power mode; use setPosition");
        }
        setMode(ServoMode.CONTINUOUS);
        this.targetPower = reversed ? -power : power;
    }

    @Override public double getPower() {
        return isContinuous() ? crServo.getPower() : 0.0;
    }

    @Override public double getTargetPower() { return targetPower; }

    @Override public double getAppliedPower() { return cache.getLastWritten(); }

    /** Continuous: open-loop power. Standard: unsupported. */
    @Override public void setVelocity(double velocity) { setPower(velocity); }

    @Override public double getVelocity() {
        return isContinuous() ? crServo.getPower() : lastMeasuredVelocity;
    }

    @Override public double getTargetVelocity() { return targetPower; }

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

    public void setPositionDegrees(double degrees) {
        double fraction = (degrees - minAngleDegrees) / (maxAngleDegrees - minAngleDegrees);
        setPosition(fraction);
    }

    public double getPositionDegrees() {
        return minAngleDegrees + getPosition() * (maxAngleDegrees - minAngleDegrees);
    }

    @Override public double getPosition() {
        if (positionSensor != null && mode == ServoMode.POSITION) {
            return positionSensor.getAsDouble();
        }
        if (isStandard()) return servo.getPosition();
        if (positionSensor != null) return positionSensor.getAsDouble();
        return lastMeasuredPosition;
    }

    @Override public double getTargetPosition() { return targetPosition; }

    @Override public Controller getPositionController() { return positionController; }

    @Override public void setPositionController(Controller controller) {
        this.positionController = Objects.requireNonNull(controller, "controller");
    }

    @Override public void setPositionLimits(double min, double max) { setRange(min, max); }

    @Override public double getPositionLimitMin() { return minPosition; }

    @Override public double getPositionLimitMax() { return maxPosition; }

    double clampPositionTarget(double position) {
        return Math.max(minPosition, Math.min(maxPosition, position));
    }

    // ---- Loop ----
    @Override public boolean update(double dtSeconds) {
        double measured = getPosition();
        if (dtSeconds > 0 && Double.isFinite(dtSeconds)) {
            lastMeasuredVelocity = (measured - lastMeasuredPosition) / dtSeconds;
        }
        lastMeasuredPosition = measured;

        double raw = mode.compute(this, dtSeconds);
        if (isStandard()) raw = clampPositionTarget(raw);
        double limited = limiter.limit(raw, dtSeconds);
        if (!cache.shouldWrite(limited)) return false;
        if (isStandard()) {
            servo.setPosition(reversed ? 1.0 - limited : limited);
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
        if (isStandard()) servo.setPosition(reversed ? 1.0 - current : current);
        else crServo.setPower(Math.max(-1.0, Math.min(1.0, current)));
        cache.recordWritten(current);
        return true;
    }

    @Override public void stop() {
        if (isContinuous()) {
            setMode(ServoMode.CONTINUOUS);
            targetPower = 0.0;
        }
        // Standard servo: hold current position (nothing to ramp down).
    }

    @Override public void stopNow() {
        targetPower = 0.0;
        positionController.reset();
        if (isContinuous()) {
            setMode(ServoMode.CONTINUOUS);
            limiter.reset(0.0);
            crServo.setPower(0.0);
            cache.recordWritten(0.0);
        }
    }

    @Override public void reset() {
        setMode(isContinuous() ? ServoMode.CONTINUOUS : ServoMode.STANDARD);
        targetPower = 0.0;
        positionController.reset();
        limiter.reset(isStandard() ? targetPosition : 0.0);
        cache.invalidate();
    }

    public Limiter getLimiter() { return limiter; }

    public PowerCache getCache() { return cache; }
}
