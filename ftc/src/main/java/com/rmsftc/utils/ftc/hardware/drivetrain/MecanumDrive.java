package com.rmsftc.utils.ftc.hardware.drivetrain;

import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.rmsftc.utils.DriveVector;
import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.ftc.hardware.Actuator;
import com.rmsftc.utils.ftc.hardware.MotorEx;

import java.util.Objects;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleUnaryOperator;

import org.firstinspires.ftc.robotcore.external.navigation.CurrentUnit;

/**
 * A four-wheel mecanum drive built on {@link Actuator}s (usually
 * {@link MotorEx}, but any actuator works).
 *
 * <p>{@link #drive} stores targets, {@link #update} pushes them through
 * each wheel's limiter/cache. Conventions: forward +, strafe right +,
 * rotate counter-clockwise +. Mix (normalized to max 1):
 * FL=f+s+r, FR=f-s-r, BL=f-s+r, BR=f+s-r. Positive power must drive
 * each wheel forward (set directions in init or
 * {@link #setDirections}).
 *
 * <p>Extras: deadband + input shaping, velocity mode (wheel targets in
 * ticks/sec via each actuator's velocity loop), field-centric with a
 * heading supplier, direction/zero-power/encoder-reset fan-out to
 * {@link MotorEx} wheels, encoder odometry, and total current draw.
 *
 * <pre>
 * MecanumDrive drive = new MecanumDrive(fl, fr, bl, br);
 * drive.setDeadband(0.05);
 * drive.setInputShaping(x -&gt; x * Math.abs(x)); // squared response
 * drive.drive(-gamepad1.left_stick_y, gamepad1.left_stick_x, -gamepad1.right_stick_x);
 * drive.update(dtSeconds);
 * </pre>
 */
public class MecanumDrive {
    private final Actuator frontLeft;
    private final Actuator frontRight;
    private final Actuator backLeft;
    private final Actuator backRight;
    private final Actuator[] wheels;

    private final double[] wheelPowers = new double[4];
    private double deadband = 0.0;
    private DoubleUnaryOperator shaping = DoubleUnaryOperator.identity();
    private boolean velocityMode = false;
    private double maxVelocityTicksPerSecond = 0.0;
    private DoubleSupplier headingSupplier = null;

    // Odometry
    private double ticksPerRev = 537.7;
    private double wheelDiameterInches = 3.77953; // 96mm mecanum
    private double trackWidthInches = 14.0;
    private double wheelBaseInches = 14.0;
    private final double[] lastEncoder = new double[4];
    private boolean odometryInitialized = false;
    private double odomX = 0.0, odomY = 0.0, odomHeading = 0.0;

    public MecanumDrive(Actuator frontLeft, Actuator frontRight,
                        Actuator backLeft, Actuator backRight) {
        this.frontLeft = Objects.requireNonNull(frontLeft, "frontLeft");
        this.frontRight = Objects.requireNonNull(frontRight, "frontRight");
        this.backLeft = Objects.requireNonNull(backLeft, "backLeft");
        this.backRight = Objects.requireNonNull(backRight, "backRight");
        this.wheels = new Actuator[]{frontLeft, frontRight, backLeft, backRight};
    }

    public MecanumDrive(DcMotorEx frontLeft, DcMotorEx frontRight,
                        DcMotorEx backLeft, DcMotorEx backRight,
                        LimiterConfig config) {
        this(new MotorEx(frontLeft, config), new MotorEx(frontRight, config),
                new MotorEx(backLeft, config), new MotorEx(backRight, config));
    }

    public MecanumDrive(DcMotorEx frontLeft, DcMotorEx frontRight,
                        DcMotorEx backLeft, DcMotorEx backRight) {
        this(frontLeft, frontRight, backLeft, backRight, new LimiterConfig());
    }

    // ---- Wheel accessors ----
    public Actuator getFrontLeft() { return frontLeft; }
    public Actuator getFrontRight() { return frontRight; }
    public Actuator getBackLeft() { return backLeft; }
    public Actuator getBackRight() { return backRight; }

    /** Wheels in order {FL, FR, BL, BR}. Returns a copy of the array. */
    public Actuator[] getWheels() { return wheels.clone(); }

    // ---- Input conditioning ----
    /** Inputs with magnitude below this become 0 (rescaled above it). Default 0. */
    public void setDeadband(double deadband) {
        if (deadband < 0.0 || deadband >= 1.0) {
            throw new IllegalArgumentException("deadband must be in [0, 1)");
        }
        this.deadband = deadband;
    }

    public double getDeadband() { return deadband; }

    /** Shaping applied per input after deadband, e.g. {@code x -> x*|x|}. */
    public void setInputShaping(DoubleUnaryOperator shaping) {
        this.shaping = Objects.requireNonNull(shaping, "shaping");
    }

    private double condition(double input) {
        double magnitude = Math.abs(input);
        if (magnitude <= deadband) return 0.0;
        double rescaled = Math.signum(input) * (magnitude - deadband) / (1.0 - deadband);
        return shaping.applyAsDouble(rescaled);
    }

    // ---- Velocity mode ----
    /**
     * When on, {@link #drive} wheel targets are scaled by
     * {@code maxVelocityTicksPerSecond} and sent via
     * {@link Actuator#setVelocity} (each wheel's velocity loop) instead
     * of raw power.
     */
    public void setVelocityMode(boolean enabled, double maxVelocityTicksPerSecond) {
        this.velocityMode = enabled;
        this.maxVelocityTicksPerSecond = maxVelocityTicksPerSecond;
    }

    public boolean isVelocityMode() { return velocityMode; }

    // ---- Driving ----
    public void drive(double forward, double strafe, double rotate) {
        forward = condition(forward);
        strafe = condition(strafe);
        rotate = condition(rotate);
        setWheelPowers(
                forward + strafe + rotate,
                forward - strafe - rotate,
                forward - strafe + rotate,
                forward + strafe - rotate);
    }

    public void drive(DriveVector vector) {
        drive(vector.forward(), vector.strafe(), vector.turn());
    }

    /** Field-centric: forward/strafe in field frame, heading CCW from field forward. */
    public void driveFieldCentric(double forward, double strafe, double rotate,
                                  double headingRadians) {
        drive(new DriveVector(forward, strafe, rotate, headingRadians));
    }

    /** Heading source for {@link #driveFieldCentric(double, double, double)}. */
    public void setHeadingSupplier(DoubleSupplier headingRadians) {
        this.headingSupplier = headingRadians;
    }

    public void driveFieldCentric(double forward, double strafe, double rotate) {
        if (headingSupplier == null) {
            throw new IllegalStateException("setHeadingSupplier(...) first");
        }
        driveFieldCentric(forward, strafe, rotate, headingSupplier.getAsDouble());
    }

    public void setWheelPowers(double fl, double fr, double bl, double br) {
        double max = Math.max(Math.max(Math.abs(fl), Math.abs(fr)),
                Math.max(Math.abs(bl), Math.abs(br)));
        if (max > 1.0) { fl /= max; fr /= max; bl /= max; br /= max; }
        wheelPowers[0] = fl; wheelPowers[1] = fr;
        wheelPowers[2] = bl; wheelPowers[3] = br;
        for (int i = 0; i < 4; i++) {
            if (velocityMode) {
                wheels[i].setVelocity(wheelPowers[i] * maxVelocityTicksPerSecond);
            } else {
                wheels[i].setPower(wheelPowers[i]);
            }
        }
    }

    /** Last computed wheel targets {FL, FR, BL, BR}, normalized, before limiting. */
    public double[] getWheelPowers() { return wheelPowers.clone(); }

    public void update(double dtSeconds) {
        for (Actuator wheel : wheels) wheel.update(dtSeconds);
        updateOdometry();
    }

    public void stop() { drive(0.0, 0.0, 0.0); }

    public void stopNow() {
        java.util.Arrays.fill(wheelPowers, 0.0);
        for (Actuator wheel : wheels) wheel.stopNow();
    }

    // ---- Fan-out to MotorEx wheels ----
    /** Sets SDK direction on every wheel that is a {@link MotorEx}. */
    public void setDirections(DcMotor.Direction fl, DcMotor.Direction fr,
                              DcMotor.Direction bl, DcMotor.Direction br) {
        DcMotor.Direction[] directions = {fl, fr, bl, br};
        for (int i = 0; i < 4; i++) {
            if (wheels[i] instanceof MotorEx) {
                ((MotorEx) wheels[i]).getMotor().setDirection(directions[i]);
            }
        }
    }

    /** Sets zero-power behavior (BRAKE/FLOAT) on every MotorEx wheel. */
    public void setZeroPowerBehavior(DcMotor.ZeroPowerBehavior behavior) {
        for (Actuator wheel : wheels) {
            if (wheel instanceof MotorEx) {
                ((MotorEx) wheel).getMotor().setZeroPowerBehavior(behavior);
            }
        }
    }

    /** Resets all wheel encoders (MotorEx wheels) and odometry. */
    public void resetEncoders() {
        for (Actuator wheel : wheels) {
            if (wheel instanceof MotorEx) ((MotorEx) wheel).resetEncoder();
        }
        odometryInitialized = false;
        resetOdometry(0.0, 0.0, 0.0);
    }

    /** Total current draw of MotorEx wheels, amps. Non-motor wheels count 0. */
    public double getCurrentAmps() {
        double total = 0.0;
        for (Actuator wheel : wheels) {
            if (wheel instanceof MotorEx) {
                total += ((MotorEx) wheel).getMotor().getCurrent(CurrentUnit.AMPS);
            }
        }
        return total;
    }

    /** Per-wheel current {FL, FR, BL, BR}, amps. */
    public double[] getWheelCurrentAmps() {
        double[] currents = new double[4];
        for (int i = 0; i < 4; i++) {
            if (wheels[i] instanceof MotorEx) {
                currents[i] = ((MotorEx) wheels[i]).getMotor().getCurrent(CurrentUnit.AMPS);
            }
        }
        return currents;
    }

    // ---- Odometry ----
    /** Geometry for encoder odometry. Defaults: 537.7 tpr, 96mm wheels, 14x14in. */
    public void setOdometryGeometry(double ticksPerRev, double wheelDiameterInches,
                                    double trackWidthInches, double wheelBaseInches) {
        this.ticksPerRev = ticksPerRev;
        this.wheelDiameterInches = wheelDiameterInches;
        this.trackWidthInches = trackWidthInches;
        this.wheelBaseInches = wheelBaseInches;
    }

    public void resetOdometry(double xInches, double yInches, double headingRadians) {
        odomX = xInches; odomY = yInches; odomHeading = headingRadians;
        odometryInitialized = false;
    }

    private void updateOdometry() {
        double[] positions = new double[4];
        for (int i = 0; i < 4; i++) positions[i] = wheels[i].getPosition();
        if (!odometryInitialized) {
            System.arraycopy(positions, 0, lastEncoder, 0, 4);
            odometryInitialized = true;
            return;
        }
        double inchesPerTick = Math.PI * wheelDiameterInches / ticksPerRev;
        double dFL = (positions[0] - lastEncoder[0]) * inchesPerTick;
        double dFR = (positions[1] - lastEncoder[1]) * inchesPerTick;
        double dBL = (positions[2] - lastEncoder[2]) * inchesPerTick;
        double dBR = (positions[3] - lastEncoder[3]) * inchesPerTick;
        System.arraycopy(positions, 0, lastEncoder, 0, 4);

        double forward = (dFL + dFR + dBL + dBR) / 4.0;
        double strafeRight = (dFL - dFR - dBL + dBR) / 4.0;
        double rotate = (dFL - dFR + dBL - dBR) / 4.0
                / ((trackWidthInches + wheelBaseInches) / 2.0);

        double midHeading = odomHeading + rotate / 2.0;
        // Robot forward/strafe-right into field x (right) / y (forward).
        odomX += strafeRight * Math.cos(midHeading) - forward * Math.sin(midHeading);
        odomY += strafeRight * Math.sin(midHeading) + forward * Math.cos(midHeading);
        odomHeading += rotate;
    }

    /** Odometry pose {xInches, yInches, headingRadians CCW from field forward}. */
    public double[] getOdometryPose() {
        return new double[]{odomX, odomY, odomHeading};
    }
}
