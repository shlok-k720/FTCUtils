package com.rmsftc.utils.ftc.hardware.drivetrain;

import com.rmsftc.utils.DriveVector;

import java.util.Objects;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleUnaryOperator;

/**
 * Swerve drive: four {@link SwerveModule}s (FL, FR, BL, BR) with
 * standard kinematics. {@link #drive} stores module states,
 * {@link #update} pushes them through each actuator's limiter/cache.
 *
 * <p>Conventions match {@link MecanumDrive}: forward +, strafe right +,
 * rotate counter-clockwise +. Module angles are radians from robot
 * forward, counter-clockwise positive. Kinematics per module at
 * (x right, y forward) inches:
 * vx = strafe - rotate*y, vy = forward + rotate*x,
 * angle = atan2(-vx, vy) (0 = forward, CCW +), speed = hypot(vx, vy),
 * normalized so no module exceeds 1 (or max velocity in velocity mode).
 *
 * <pre>
 * SwerveDrive drive = new SwerveDrive(fl, fr, bl, br, 14.0, 14.0);
 * drive.setDeadband(0.05);
 * drive.driveFieldCentric(-gamepad1.left_stick_y, gamepad1.left_stick_x,
 *         -gamepad1.right_stick_x, headingRadians);
 * drive.update(dtSeconds);
 * </pre>
 */
public class SwerveDrive {
    private final SwerveModule[] modules;
    private final double trackWidthInches;
    private final double wheelBaseInches;
    private double deadband = 0.0;
    private DoubleUnaryOperator shaping = DoubleUnaryOperator.identity();
    private boolean optimize = true;
    private boolean velocityMode = false;
    private double maxVelocityTicksPerSecond = 0.0;
    private DoubleSupplier headingSupplier = null;

    public SwerveDrive(SwerveModule frontLeft, SwerveModule frontRight,
                       SwerveModule backLeft, SwerveModule backRight,
                       double trackWidthInches, double wheelBaseInches) {
        this.modules = new SwerveModule[]{
                Objects.requireNonNull(frontLeft, "frontLeft"),
                Objects.requireNonNull(frontRight, "frontRight"),
                Objects.requireNonNull(backLeft, "backLeft"),
                Objects.requireNonNull(backRight, "backRight")};
        this.trackWidthInches = trackWidthInches;
        this.wheelBaseInches = wheelBaseInches;
    }

    /** Square 14x14in default geometry. */
    public SwerveDrive(SwerveModule fl, SwerveModule fr, SwerveModule bl, SwerveModule br) {
        this(fl, fr, bl, br, 14.0, 14.0);
    }

    public SwerveModule getFrontLeft() { return modules[0]; }
    public SwerveModule getFrontRight() { return modules[1]; }
    public SwerveModule getBackLeft() { return modules[2]; }
    public SwerveModule getBackRight() { return modules[3]; }
    public SwerveModule[] getModules() { return modules.clone(); }

    public void setDeadband(double deadband) {
        if (deadband < 0.0 || deadband >= 1.0) {
            throw new IllegalArgumentException("deadband must be in [0, 1)");
        }
        this.deadband = deadband;
    }

    public void setInputShaping(DoubleUnaryOperator shaping) {
        this.shaping = Objects.requireNonNull(shaping, "shaping");
    }

    /** Flip module 180 + negate speed when that steers less. Default on. */
    public void setOptimize(boolean optimize) { this.optimize = optimize; }

    /** Drive wheels via velocity loop scaled to max ticks/sec. */
    public void setVelocityMode(boolean enabled, double maxVelocityTicksPerSecond) {
        this.velocityMode = enabled;
        this.maxVelocityTicksPerSecond = maxVelocityTicksPerSecond;
    }

    public boolean isVelocityMode() { return velocityMode; }

    private double condition(double input) {
        double magnitude = Math.abs(input);
        if (magnitude <= deadband) return 0.0;
        double rescaled = Math.signum(input) * (magnitude - deadband) / (1.0 - deadband);
        return shaping.applyAsDouble(rescaled);
    }

    public void drive(double forward, double strafe, double rotate) {
        forward = condition(forward);
        strafe = condition(strafe);
        rotate = condition(rotate);
        double halfTrack = trackWidthInches / 2.0;
        double halfBase = wheelBaseInches / 2.0;
        // Module positions {x right, y forward}: FL, FR, BL, BR.
        double[][] positions = {
                {-halfTrack, halfBase}, {halfTrack, halfBase},
                {-halfTrack, -halfBase}, {halfTrack, -halfBase}};
        // Rotate is dimensionless input; scale by geometry so a full
        // rotate input is comparable to full translation.
        double radius = Math.hypot(halfTrack, halfBase);
        double[] angles = new double[4];
        double[] speeds = new double[4];
        double maxSpeed = 0.0;
        for (int i = 0; i < 4; i++) {
            double vx = strafe - rotate * positions[i][1] / radius;
            double vy = forward + rotate * positions[i][0] / radius;
            speeds[i] = Math.hypot(vx, vy);
            angles[i] = speeds[i] < 1e-9
                    ? modules[i].getTargetAngleRadians()
                    : Math.atan2(-vx, vy);
            maxSpeed = Math.max(maxSpeed, speeds[i]);
        }
        if (maxSpeed > 1.0) {
            for (int i = 0; i < 4; i++) speeds[i] /= maxSpeed;
        }
        for (int i = 0; i < 4; i++) {
            double speed = velocityMode
                    ? speeds[i] * maxVelocityTicksPerSecond : speeds[i];
            modules[i].setState(angles[i], speed, optimize, velocityMode);
        }
    }

    public void drive(DriveVector vector) {
        drive(vector.forward(), vector.strafe(), vector.turn());
    }

    public void driveFieldCentric(double forward, double strafe, double rotate,
                                  double headingRadians) {
        drive(new DriveVector(forward, strafe, rotate, headingRadians));
    }

    public void setHeadingSupplier(DoubleSupplier headingRadians) {
        this.headingSupplier = headingRadians;
    }

    public void driveFieldCentric(double forward, double strafe, double rotate) {
        if (headingSupplier == null) {
            throw new IllegalStateException("setHeadingSupplier(...) first");
        }
        driveFieldCentric(forward, strafe, rotate, headingSupplier.getAsDouble());
    }

    /** Point all modules at their corners (X-lock) with zero speed. */
    public void lock() {
        double ht = trackWidthInches / 2.0, hb = wheelBaseInches / 2.0;
        double[] cornerAngles = {
                Math.atan2(ht, hb), Math.atan2(-ht, hb),
                Math.atan2(ht, -hb), Math.atan2(-ht, -hb)};
        for (int i = 0; i < 4; i++) {
            modules[i].setState(cornerAngles[i], 0.0, false, velocityMode);
        }
    }

    public void update(double dtSeconds) {
        for (SwerveModule module : modules) module.update(dtSeconds);
    }

    public void stop() {
        for (SwerveModule module : modules) module.stop();
    }

    public void stopNow() {
        for (SwerveModule module : modules) module.stopNow();
    }

    /** Module target angles {FL, FR, BL, BR}, radians CCW from forward. */
    public double[] getModuleAngles() {
        double[] angles = new double[4];
        for (int i = 0; i < 4; i++) angles[i] = modules[i].getTargetAngleRadians();
        return angles;
    }

    /** Module target speeds {FL, FR, BL, BR} (power or ticks/sec). */
    public double[] getModuleSpeeds() {
        double[] speeds = new double[4];
        for (int i = 0; i < 4; i++) speeds[i] = modules[i].getTargetSpeed();
        return speeds;
    }
}
