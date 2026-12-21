package com.rmsftc.utils.ftc.hardware;

import com.qualcomm.robotcore.hardware.DcMotorSimple;
import com.qualcomm.robotcore.hardware.Servo;

import java.util.Objects;

/**
 * Which way an actuator's positive command points. FTCUtils' own type
 * so motors and servos share one direction vocabulary; convert to the
 * SDK types with {@link #toMotor()} / {@link #toServo()} at the edge.
 *
 * <pre>
 * lift.setDirection(Direction.REVERSE);
 * drive.setDirections(Direction.REVERSE, Direction.FORWARD,
 *                     Direction.REVERSE, Direction.FORWARD);
 * </pre>
 */
public enum Direction {
    FORWARD(1.0),
    REVERSE(-1.0);

    private final double sign;

    Direction(double sign) { this.sign = sign; }

    /** +1 for FORWARD, -1 for REVERSE. */
    public double sign() { return sign; }

    public boolean isReversed() { return this == REVERSE; }

    public Direction opposite() { return this == FORWARD ? REVERSE : FORWARD; }

    /** SDK motor / continuous-servo direction. */
    public DcMotorSimple.Direction toMotor() {
        return this == FORWARD ? DcMotorSimple.Direction.FORWARD
                : DcMotorSimple.Direction.REVERSE;
    }

    /** SDK standard-servo direction. */
    public Servo.Direction toServo() {
        return this == FORWARD ? Servo.Direction.FORWARD : Servo.Direction.REVERSE;
    }

    public static Direction fromMotor(DcMotorSimple.Direction direction) {
        Objects.requireNonNull(direction, "direction");
        return direction == DcMotorSimple.Direction.FORWARD ? FORWARD : REVERSE;
    }

    public static Direction fromServo(Servo.Direction direction) {
        Objects.requireNonNull(direction, "direction");
        return direction == Servo.Direction.FORWARD ? FORWARD : REVERSE;
    }
}
