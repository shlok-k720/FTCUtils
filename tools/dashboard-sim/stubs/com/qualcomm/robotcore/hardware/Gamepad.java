// SIMULATOR STUB — mirrors the FTC SDK Gamepad surface the dashboard
// uses (public volatile fields, copy/reset/atRest). Never shipped.
package com.qualcomm.robotcore.hardware;

import org.firstinspires.ftc.robotcore.internal.ui.GamepadUser;

public class Gamepad {
    public enum Type { UNKNOWN, SONY_PS4, SONY_PS5, XBOX_360 }

    public volatile Type type = Type.UNKNOWN;
    public volatile float left_stick_x, left_stick_y;
    public volatile float right_stick_x, right_stick_y;
    public volatile boolean dpad_up, dpad_down, dpad_left, dpad_right;
    public volatile boolean a, b, x, y, guide, start, back;
    public volatile boolean left_bumper, right_bumper;
    public volatile boolean left_stick_button, right_stick_button;
    public volatile float left_trigger, right_trigger;
    public volatile boolean left_trigger_pressed, right_trigger_pressed;
    public volatile boolean circle, cross, triangle, square;
    public volatile boolean share, options, ps;
    public volatile boolean touchpad, touchpad_finger_1, touchpad_finger_2;
    public volatile float touchpad_finger_1_x, touchpad_finger_1_y;
    public volatile float touchpad_finger_2_x, touchpad_finger_2_y;
    public volatile int id;
    public volatile long timestamp;

    private float triggerThreshold = 0.5f;
    private GamepadUser user;
    private boolean prevA;
    private boolean lastCopiedA;

    public void setTriggerThreshold(float threshold) {
        triggerThreshold = threshold;
    }

    public float getTriggerThreshold() {
        return triggerThreshold;
    }

    public GamepadUser getUser() {
        return user;
    }

    public void setUser(GamepadUser user) {
        this.user = user;
    }

    public boolean aWasPressed() {
        return a && !prevA;
    }

    public boolean aWasReleased() {
        return !a && prevA;
    }

    public void copy(Gamepad other) {
        // Mirror the SDK: edge state is recomputed from the
        // copied values on every copy, against the previously
        // copied state (direct field writes do not move it).
        prevA = lastCopiedA;
        lastCopiedA = other.a;
        type = other.type;
        user = other.user;
        left_stick_x = other.left_stick_x;
        left_stick_y = other.left_stick_y;
        right_stick_x = other.right_stick_x;
        right_stick_y = other.right_stick_y;
        dpad_up = other.dpad_up;
        dpad_down = other.dpad_down;
        dpad_left = other.dpad_left;
        dpad_right = other.dpad_right;
        a = other.a; b = other.b; x = other.x; y = other.y;
        guide = other.guide; start = other.start; back = other.back;
        left_bumper = other.left_bumper;
        right_bumper = other.right_bumper;
        left_stick_button = other.left_stick_button;
        right_stick_button = other.right_stick_button;
        left_trigger = other.left_trigger;
        right_trigger = other.right_trigger;
        left_trigger_pressed = other.left_trigger_pressed;
        right_trigger_pressed = other.right_trigger_pressed;
        circle = other.circle; cross = other.cross;
        triangle = other.triangle; square = other.square;
        share = other.share; options = other.options; ps = other.ps;
        touchpad = other.touchpad;
        touchpad_finger_1 = other.touchpad_finger_1;
        touchpad_finger_2 = other.touchpad_finger_2;
        touchpad_finger_1_x = other.touchpad_finger_1_x;
        touchpad_finger_1_y = other.touchpad_finger_1_y;
        touchpad_finger_2_x = other.touchpad_finger_2_x;
        touchpad_finger_2_y = other.touchpad_finger_2_y;
        left_trigger_pressed = left_trigger > triggerThreshold;
        right_trigger_pressed = right_trigger > triggerThreshold;
        id = other.id;
        timestamp = other.timestamp;
    }

    public void reset() {
        copy(new Gamepad());
    }

    public boolean atRest() {
        return left_stick_x == 0 && left_stick_y == 0
                && right_stick_x == 0 && right_stick_y == 0
                && left_trigger == 0 && right_trigger == 0
                && !a && !b && !x && !y
                && !dpad_up && !dpad_down && !dpad_left && !dpad_right
                && !left_bumper && !right_bumper;
    }
}
