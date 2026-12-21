package com.rmsftc.utils.ftc.hardware.drivetrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.qualcomm.robotcore.hardware.DcMotor;
import com.rmsftc.utils.ftc.hardware.Actuator;
import com.rmsftc.utils.ftc.hardware.Direction;
import com.rmsftc.utils.ftc.hardware.MotorEx;
import com.rmsftc.utils.test.hardware.FakeDcMotorEx;

import org.junit.jupiter.api.Test;

class DriveBeefUpTest {
    private final FakeDcMotorEx fl = new FakeDcMotorEx();
    private final FakeDcMotorEx fr = new FakeDcMotorEx();
    private final FakeDcMotorEx bl = new FakeDcMotorEx();
    private final FakeDcMotorEx br = new FakeDcMotorEx();

    private MecanumDrive mecanum() {
        return new MecanumDrive(fl, fr, bl, br);
    }

    @Test
    void wheelAccessorsAreActuators() {
        MotorEx a = new MotorEx(fl), b = new MotorEx(fr), c = new MotorEx(bl), d = new MotorEx(br);
        MecanumDrive drive = new MecanumDrive(a, b, c, d);
        assertSame(a, drive.getFrontLeft());
        assertSame(d, drive.getBackRight());
        assertEquals(4, drive.getWheels().length);
        Actuator wheel = drive.getFrontRight();
        assertSame(b, wheel);
    }

    @Test
    void deadbandAndShaping() {
        MecanumDrive drive = mecanum();
        drive.setDeadband(0.1);
        drive.drive(0.05, 0, 0);
        assertArrayEquals(new double[]{0, 0, 0, 0}, drive.getWheelPowers(), 1e-9);
        drive.drive(0.55, 0, 0); // rescaled: (0.55-0.1)/0.9 = 0.5
        assertEquals(0.5, drive.getWheelPowers()[0], 1e-9);
        drive.setDeadband(0.0);
        drive.setInputShaping(x -> x * Math.abs(x));
        drive.drive(0.5, 0, 0);
        assertEquals(0.25, drive.getWheelPowers()[0], 1e-9);
    }

    @Test
    void velocityModeScalesWheelTargets() {
        MotorEx[] motors = {new MotorEx(fl), new MotorEx(fr), new MotorEx(bl), new MotorEx(br)};
        for (MotorEx m : motors) {
            m.getVelocityController().kV.set(1.0 / 2800.0);
        }
        MecanumDrive drive = new MecanumDrive(motors[0], motors[1], motors[2], motors[3]);
        drive.setVelocityMode(true, 2000);
        drive.drive(0.5, 0, 0);
        assertTrue(drive.isVelocityMode());
        for (MotorEx m : motors) assertEquals(1000.0, m.getTargetVelocity(), 1e-9);
        drive.update(0.02);
        assertTrue(fl.getPower() > 0.3);
    }

    @Test
    void fanOutDirectionZeroPowerEncodersCurrent() {
        MecanumDrive drive = mecanum();
        drive.setDirections(Direction.REVERSE, Direction.FORWARD,
                Direction.REVERSE, Direction.FORWARD);
        assertEquals(DcMotor.Direction.REVERSE, fl.getDirection());
        assertEquals(Direction.REVERSE, drive.getFrontLeft().getDirection());
        assertEquals(DcMotor.Direction.FORWARD, fr.getDirection());
        drive.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.BRAKE);
        assertEquals(DcMotor.ZeroPowerBehavior.BRAKE, bl.getZeroPowerBehavior());
        drive.drive(0.5, 0, 0);
        drive.update(0.02);
        for (FakeDcMotorEx f : new FakeDcMotorEx[]{fl, fr, bl, br}) f.advance(0.1);
        drive.resetEncoders();
        assertEquals(0, fl.getCurrentPosition());
        assertTrue(drive.getCurrentAmps() >= 0.0);
        assertEquals(4, drive.getWheelCurrentAmps().length);
    }

    @Test
    void odometryTracksForwardDrive() {
        MecanumDrive drive = mecanum();
        drive.setOdometryGeometry(537.7, 3.77953, 14, 14);
        drive.update(0.02); // initialize encoders
        drive.drive(0.5, 0, 0);
        for (int i = 0; i < 100; i++) {
            drive.update(0.02);
            for (FakeDcMotorEx f : new FakeDcMotorEx[]{fl, fr, bl, br}) f.advance(0.02);
        }
        drive.update(0.02);
        double[] pose = drive.getOdometryPose();
        assertTrue(pose[1] > 5.0, "y=" + pose[1]);
        assertEquals(0.0, pose[0], 0.5);
        assertEquals(0.0, pose[2], 0.05);
    }

    @Test
    void fieldCentricWithHeadingSupplier() {
        MecanumDrive drive = mecanum();
        drive.setHeadingSupplier(() -> Math.PI / 2); // facing field left
        drive.driveFieldCentric(1.0, 0, 0);
        double[] powers = drive.getWheelPowers();
        // DriveVector/Pedro heading convention: pure strafe mix, opposite signs.
        assertTrue(powers[0] < -0.9 && powers[1] > 0.9, java.util.Arrays.toString(powers));
    }

    private SwerveDrive swerve(FakeDcMotorEx[] drives, FakeDcMotorEx[] steers) {
        SwerveModule[] modules = new SwerveModule[4];
        for (int i = 0; i < 4; i++) {
            modules[i] = new SwerveModule(new MotorEx(drives[i]), new MotorEx(steers[i]));
            modules[i].setSteerUnitsPerRadian(100.0);
        }
        return new SwerveDrive(modules[0], modules[1], modules[2], modules[3], 14, 14);
    }

    @Test
    void swerveForwardAndStrafeKinematics() {
        FakeDcMotorEx[] drives = {new FakeDcMotorEx(), new FakeDcMotorEx(),
                new FakeDcMotorEx(), new FakeDcMotorEx()};
        FakeDcMotorEx[] steers = {new FakeDcMotorEx(), new FakeDcMotorEx(),
                new FakeDcMotorEx(), new FakeDcMotorEx()};
        SwerveDrive drive = swerve(drives, steers);
        drive.drive(1.0, 0, 0);
        assertArrayEquals(new double[]{0, 0, 0, 0}, drive.getModuleAngles(), 1e-9);
        assertArrayEquals(new double[]{1, 1, 1, 1}, drive.getModuleSpeeds(), 1e-9);
        drive.update(0.02);
        assertEquals(1.0, drives[0].getPower(), 1e-9);

        drive.drive(0, 1.0, 0); // strafe right: modules point right (-90deg CCW convention)
        for (double angle : drive.getModuleAngles()) {
            assertEquals(-Math.PI / 2, angle, 1e-9);
        }
    }

    @Test
    void swerveRotateAndOptimizeAndLock() {
        FakeDcMotorEx[] drives = {new FakeDcMotorEx(), new FakeDcMotorEx(),
                new FakeDcMotorEx(), new FakeDcMotorEx()};
        FakeDcMotorEx[] steers = {new FakeDcMotorEx(), new FakeDcMotorEx(),
                new FakeDcMotorEx(), new FakeDcMotorEx()};
        SwerveDrive drive = swerve(drives, steers);
        drive.drive(0, 0, 1.0); // rotate CCW: modules tangent
        double[] speeds = drive.getModuleSpeeds();
        for (double speed : speeds) assertEquals(1.0, Math.abs(speed), 1e-9);
        drive.lock();
        for (double speed : drive.getModuleSpeeds()) assertEquals(0.0, speed, 1e-9);
        drive.stopNow();
        assertEquals(0.0, drives[0].getPower(), 1e-9);
    }

    @Test
    void swerveFieldCentricAndVelocityMode() {
        FakeDcMotorEx[] drives = {new FakeDcMotorEx(), new FakeDcMotorEx(),
                new FakeDcMotorEx(), new FakeDcMotorEx()};
        FakeDcMotorEx[] steers = {new FakeDcMotorEx(), new FakeDcMotorEx(),
                new FakeDcMotorEx(), new FakeDcMotorEx()};
        SwerveDrive drive = swerve(drives, steers);
        drive.setVelocityMode(true, 2000);
        drive.driveFieldCentric(0.5, 0, 0, 0.0);
        for (double speed : drive.getModuleSpeeds()) assertEquals(1000.0, speed, 1e-9);
        assertSame(drive.getFrontLeft(), drive.getModules()[0]);
    }
}
