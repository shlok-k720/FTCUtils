package com.rmsftc.utils.ftc.hardware.drivetrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.rmsftc.utils.control.LimiterConfig;
import com.rmsftc.utils.ftc.hardware.MotorEx;
import com.rmsftc.utils.test.hardware.FakeDcMotorEx;

import org.junit.jupiter.api.Test;

class MecanumDriveTest {
    private final FakeDcMotorEx fl = new FakeDcMotorEx();
    private final FakeDcMotorEx fr = new FakeDcMotorEx();
    private final FakeDcMotorEx bl = new FakeDcMotorEx();
    private final FakeDcMotorEx br = new FakeDcMotorEx();

    private int totalWrites() {
        return fl.getPowerWriteCount() + fr.getPowerWriteCount()
                + bl.getPowerWriteCount() + br.getPowerWriteCount();
    }

    @Test
    void convenienceConstructorSharesConfigButNotLimiterState() {
        LimiterConfig config = new LimiterConfig(c -> c.maxRate.set(1.0));
        MecanumDrive drive = new MecanumDrive(fl, fr, bl, br, config);
        drive.drive(1.0, 0.0, 0.0);
        drive.update(0.1);
        // Each wheel ramped by its own limiter: all at 0.1, not one at 0.1
        // and the rest suppressed by a shared cache/limiter.
        for (FakeDcMotorEx fake : new FakeDcMotorEx[]{fl, fr, bl, br}) {
            assertEquals(1, fake.getPowerWriteCount());
            assertEquals(0.1, fake.getPowerHistory().get(0), 1e-12);
        }
        // Retuning the shared config retunes every wheel.
        config.maxRate.set(10.0);
        drive.update(0.1);
        assertEquals(1.0, fl.getPowerHistory().get(1), 1e-12);
    }

    @Test
    void defaultConstructorAndUnchangedDriveSkipsWrites() {
        MecanumDrive drive = new MecanumDrive(fl, fr, bl, br);
        drive.drive(0.5, 0.0, 0.0);
        drive.update(0.02);
        assertEquals(4, totalWrites());
        drive.update(0.02);
        drive.update(0.02);
        assertEquals(4, totalWrites());
        assertArrayEquals(new double[]{0.5, 0.5, 0.5, 0.5}, drive.getWheelPowers(), 1e-12);
    }

    @Test
    void motorExConstructorAndStopNowFanOut() {
        MecanumDrive drive = new MecanumDrive(
                new MotorEx(fl), new MotorEx(fr), new MotorEx(bl), new MotorEx(br));
        drive.drive(0.0, 0.0, 0.5);
        drive.update(0.02);
        assertEquals(4, totalWrites());
        drive.stopNow();
        assertEquals(8, totalWrites());
        for (FakeDcMotorEx fake : new FakeDcMotorEx[]{fl, fr, bl, br}) {
            assertEquals(0.0, fake.getPowerHistory().get(1), 0.0);
        }
        assertArrayEquals(new double[]{0, 0, 0, 0}, drive.getWheelPowers(), 0.0);
        // After stopNow the targets are zero, so update writes nothing new.
        drive.update(0.02);
        assertEquals(8, totalWrites());
    }

    @Test
    void stopRampsThroughUpdate() {
        LimiterConfig config = new LimiterConfig(c -> c.maxRate.set(1.0));
        MecanumDrive drive = new MecanumDrive(fl, fr, bl, br, config);
        drive.drive(1.0, 0.0, 0.0);
        drive.update(1.0);
        drive.stop();
        drive.update(0.25);
        assertEquals(0.75, fl.getPowerHistory().get(1), 1e-12);
    }
}
