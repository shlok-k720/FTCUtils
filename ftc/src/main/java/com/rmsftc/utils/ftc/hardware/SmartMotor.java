package com.rmsftc.utils.ftc.hardware;

import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.rmsftc.utils.control.Limiter;
import com.rmsftc.utils.control.LimiterConfig;

import java.util.Objects;

public class SmartMotor {
    DcMotorEx motor;

    Limiter limiter;
    private double targetPower = 0;

    public SmartMotor(DcMotorEx motor, LimiterConfig config) {
        // Fail here, where the wiring mistake is, not as an NPE in
        // update() loops later. (Non-finite powers are warned about
        // by the Limiter, edge-triggered, so they are not logged here.)
        this.motor = Objects.requireNonNull(motor, "motor");
        this.limiter = Objects.requireNonNull(config, "config").limiter();
    }

    public void setPower(double power) {
        this.targetPower = power;
    }

    /**
     * Pushes the last {@link #setPower(double)} target through the
     * limiter to the motor. Call once per loop with the loop's dt in
     * seconds; the limiter ramps the power toward the target by at most
     * {@code maxRate * dt} per call.
     */
    public void update(double dtSeconds) {
        motor.setPower(limiter.limit(targetPower, dtSeconds));
    }

}
