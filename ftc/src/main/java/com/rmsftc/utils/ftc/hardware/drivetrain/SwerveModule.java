package com.rmsftc.utils.ftc.hardware.drivetrain;

import com.rmsftc.utils.ftc.hardware.Actuator;

import java.util.Objects;

/**
 * One swerve module: a drive {@link Actuator} and a steer
 * {@link Actuator}. Steer position units are converted with
 * {@code steerUnitsPerRadian} (1.0 if the steer actuator already takes
 * radians; encoder ticks-per-radian for a {@code MotorEx} steer with a
 * position controller; 1/(2pi) for a 0..1 servo per revolution).
 * {@code angleOffsetRadians} is added to every steer target (module
 * zero calibration).
 */
public class SwerveModule {
    private final Actuator drive;
    private final Actuator steer;
    private double steerUnitsPerRadian = 1.0;
    private double angleOffsetRadians = 0.0;
    private double targetAngleRadians = 0.0;
    private double targetSpeed = 0.0;

    public SwerveModule(Actuator drive, Actuator steer) {
        this.drive = Objects.requireNonNull(drive, "drive");
        this.steer = Objects.requireNonNull(steer, "steer");
    }

    public SwerveModule(Actuator drive, Actuator steer,
                        double steerUnitsPerRadian, double angleOffsetRadians) {
        this(drive, steer);
        setSteerUnitsPerRadian(steerUnitsPerRadian);
        this.angleOffsetRadians = angleOffsetRadians;
    }

    public Actuator getDrive() { return drive; }
    public Actuator getSteer() { return steer; }

    public void setSteerUnitsPerRadian(double units) {
        if (units == 0.0 || !Double.isFinite(units)) {
            throw new IllegalArgumentException("steerUnitsPerRadian must be finite and non-zero");
        }
        this.steerUnitsPerRadian = units;
    }

    public void setAngleOffsetRadians(double offset) { this.angleOffsetRadians = offset; }

    /** Current module angle, radians, from steer position. */
    public double getAngleRadians() {
        return steer.getPosition() / steerUnitsPerRadian - angleOffsetRadians;
    }

    public double getTargetAngleRadians() { return targetAngleRadians; }
    public double getTargetSpeed() { return targetSpeed; }

    /**
     * Sets module state. With {@code optimize}, if the target angle is
     * more than 90 degrees from current, flip angle by 180 and negate
     * speed (shorter steer travel). Speed is power (-1..1) or, in
     * velocity mode, ticks/sec scaled by the drive.
     */
    public void setState(double angleRadians, double speed,
                         boolean optimize, boolean velocityMode) {
        if (optimize) {
            double delta = wrapPi(angleRadians - getAngleRadians());
            if (Math.abs(delta) > Math.PI / 2.0) {
                angleRadians += Math.PI;
                speed = -speed;
            }
        }
        // Steer the short way from current angle (no multi-turn windup).
        double current = getAngleRadians();
        angleRadians = current + wrapPi(angleRadians - current);
        this.targetAngleRadians = angleRadians;
        this.targetSpeed = speed;
        steer.setPosition((angleRadians + angleOffsetRadians) * steerUnitsPerRadian);
        if (velocityMode) drive.setVelocity(speed);
        else drive.setPower(speed);
    }

    public void update(double dtSeconds) {
        drive.update(dtSeconds);
        steer.update(dtSeconds);
    }

    public void stop() {
        targetSpeed = 0.0;
        drive.stop();
    }

    public void stopNow() {
        targetSpeed = 0.0;
        drive.stopNow();
        steer.stopNow();
    }

    static double wrapPi(double angle) {
        while (angle > Math.PI) angle -= 2.0 * Math.PI;
        while (angle <= -Math.PI) angle += 2.0 * Math.PI;
        return angle;
    }
}
