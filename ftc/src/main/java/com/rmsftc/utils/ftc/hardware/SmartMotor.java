package com.rmsftc.utils.ftc.hardware;

import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.rmsftc.utils.control.LimiterConfig;

/**
 * The original power-target + rate-limiter motor wrapper.
 *
 * @deprecated Use {@link MotorEx}, which adds a
 * {@code com.rmsftc.utils.control.PowerCache} so unchanged powers are not
 * rewritten to the motor every loop. This class is kept for one release as
 * a subclass so existing code keeps compiling; {@code update(dt)} now also
 * returns whether a write was sent (ignoring the return value is fine).
 * Migration is a rename: {@code new SmartMotor(motor, config)} becomes
 * {@code new MotorEx(motor, config)}.
 */
@Deprecated
public class SmartMotor extends MotorEx {
    public SmartMotor(DcMotorEx motor, LimiterConfig config) {
        super(motor, config);
    }
}
