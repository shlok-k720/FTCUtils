package com.rmsftc.utils.ftc.dashboard;

import com.qualcomm.robotcore.hardware.Gamepad;

/**
 * A browser-driven gamepad that merges into a real one.
 *
 * <p>How injection works: the SDK copies Driver Station data
 * <em>into</em> the active OpMode's {@code gamepad1}/{@code gamepad2}
 * instances — iterative OpModes in {@code internalPreUserCode}
 * before each {@code loop()}, {@code LinearOpMode} as each packet
 * arrives — by calling {@link Gamepad#copy(Gamepad)}, which is
 * public and non-final. So a {@code VirtualGamepad} swapped into
 * {@code opMode.gamepad1} receives every real update through
 * {@link #copy(Gamepad)} and merges the browser overlay on top
 * before user code reads it. No SDK fork, no reflection.
 *
 * <p>Merge rules: a virtual stick axis wins while it is deflected
 * (otherwise the real stick shows through), buttons are OR-ed,
 * triggers take the max. {@link #clear()} releases everything
 * back to the physical gamepad.
 *
 * <p>Poll/merge API for code that would rather not swap instances:
 * keep the {@code VirtualGamepad}, call
 * {@link #applyTo(Gamepad)} on a scratch {@code Gamepad} each loop
 * (after copying the real one into it), and read the scratch.
 *
 * <p>Honest limits: rumble/LED calls on a swapped-in instance
 * queue on the virtual pad, not the physical one; edge detection
 * ({@code aWasPressed()} etc.) sees the merged state, which is
 * what user code wants; and if the OpMode captured
 * {@code gamepad1} into its own field at init, it keeps reading
 * the original instance (read {@code gamepad1} fresh each loop,
 * as most code does). {@link com.rmsftc.utils.ftc.dashboard.pages.GamepadPage}
 * manages install/restore, the opt-in toggle, and auto-release.
 */
public class VirtualGamepad extends Gamepad {

    private volatile float vLeftX, vLeftY, vRightX, vRightY;
    private volatile float vLeftTrigger, vRightTrigger;
    private volatile boolean vA, vB, vX, vY;
    private volatile boolean vDpadUp, vDpadDown, vDpadLeft, vDpadRight;
    private volatile boolean vLeftBumper, vRightBumper;
    private volatile boolean vLeftStickButton, vRightStickButton;
    private volatile boolean vStart, vBack, vGuide;
    private volatile long lastInputMs;

    /** SDK entry point: take the real update, then merge overlay. */
    @Override
    public void copy(Gamepad real) {
        super.copy(real);
        applyTo(this);
    }

    /** Merge the virtual overlay onto {@code target} in place. */
    public void applyTo(Gamepad target) {
        if (Math.abs(vLeftX) > 0.001f) target.left_stick_x = vLeftX;
        if (Math.abs(vLeftY) > 0.001f) target.left_stick_y = vLeftY;
        if (Math.abs(vRightX) > 0.001f) target.right_stick_x = vRightX;
        if (Math.abs(vRightY) > 0.001f) target.right_stick_y = vRightY;
        target.left_trigger = Math.max(target.left_trigger, vLeftTrigger);
        target.right_trigger = Math.max(target.right_trigger, vRightTrigger);
        target.left_trigger_pressed = target.left_trigger > 0.2f;
        target.right_trigger_pressed = target.right_trigger > 0.2f;
        target.a |= vA;
        target.b |= vB;
        target.x |= vX;
        target.y |= vY;
        target.dpad_up |= vDpadUp;
        target.dpad_down |= vDpadDown;
        target.dpad_left |= vDpadLeft;
        target.dpad_right |= vDpadRight;
        target.left_bumper |= vLeftBumper;
        target.right_bumper |= vRightBumper;
        target.left_stick_button |= vLeftStickButton;
        target.right_stick_button |= vRightStickButton;
        target.start |= vStart;
        target.back |= vBack;
        target.guide |= vGuide;
        // PS4/PS5 aliases mirror the Xbox names.
        target.cross = target.a;
        target.circle = target.b;
        target.square = target.x;
        target.triangle = target.y;
    }

    private void touch() {
        lastInputMs = System.currentTimeMillis();
    }

    /** When browser input last arrived (epoch ms, 0 = never). */
    public long lastInputMs() {
        return lastInputMs;
    }

    /** True while any virtual control is deflected/pressed. */
    public boolean isActive() {
        return Math.abs(vLeftX) > 0.001f || Math.abs(vLeftY) > 0.001f
                || Math.abs(vRightX) > 0.001f || Math.abs(vRightY) > 0.001f
                || vLeftTrigger > 0.001f || vRightTrigger > 0.001f
                || vA || vB || vX || vY || vDpadUp || vDpadDown
                || vDpadLeft || vDpadRight || vLeftBumper || vRightBumper
                || vLeftStickButton || vRightStickButton
                || vStart || vBack || vGuide;
    }

    /** Release every virtual control (physical pad shows through). */
    public void clear() {
        vLeftX = vLeftY = vRightX = vRightY = 0f;
        vLeftTrigger = vRightTrigger = 0f;
        vA = vB = vX = vY = false;
        vDpadUp = vDpadDown = vDpadLeft = vDpadRight = false;
        vLeftBumper = vRightBumper = false;
        vLeftStickButton = vRightStickButton = false;
        vStart = vBack = vGuide = false;
    }

    private static float clampAxis(double value) {
        if (Double.isNaN(value)) return 0f;
        return (float) Math.max(-1.0, Math.min(1.0, value));
    }

    private static float clampTrigger(double value) {
        if (Double.isNaN(value)) return 0f;
        return (float) Math.max(0.0, Math.min(1.0, value));
    }

    /** Set both sticks at once (each axis -1..1, y down-positive
     *  like the SDK). */
    public void setSticks(double leftX, double leftY,
                          double rightX, double rightY) {
        vLeftX = clampAxis(leftX);
        vLeftY = clampAxis(leftY);
        vRightX = clampAxis(rightX);
        vRightY = clampAxis(rightY);
        touch();
    }

    public void setTriggers(double left, double right) {
        vLeftTrigger = clampTrigger(left);
        vRightTrigger = clampTrigger(right);
        touch();
    }

    /** Set one button by SDK name ("a", "dpad_up", "left_bumper",
     *  ...). Unknown names are ignored. Returns true if known. */
    public boolean setButton(String name, boolean pressed) {
        if (name == null) return false;
        switch (name) {
            case "a": case "cross": vA = pressed; break;
            case "b": case "circle": vB = pressed; break;
            case "x": case "square": vX = pressed; break;
            case "y": case "triangle": vY = pressed; break;
            case "dpad_up": vDpadUp = pressed; break;
            case "dpad_down": vDpadDown = pressed; break;
            case "dpad_left": vDpadLeft = pressed; break;
            case "dpad_right": vDpadRight = pressed; break;
            case "left_bumper": vLeftBumper = pressed; break;
            case "right_bumper": vRightBumper = pressed; break;
            case "left_stick_button": vLeftStickButton = pressed; break;
            case "right_stick_button": vRightStickButton = pressed; break;
            case "start": case "options": vStart = pressed; break;
            case "back": case "share": vBack = pressed; break;
            case "guide": case "ps": vGuide = pressed; break;
            default: return false;
        }
        touch();
        return true;
    }

    /** Heartbeat without changing state (browser still connected). */
    public void heartbeat() {
        touch();
    }

    /** JSON of the virtual overlay alone (for the web UI). */
    public String overlayJson() {
        return Json.obj()
                .put("left_stick_x", vLeftX).put("left_stick_y", vLeftY)
                .put("right_stick_x", vRightX).put("right_stick_y", vRightY)
                .put("left_trigger", vLeftTrigger)
                .put("right_trigger", vRightTrigger)
                .put("a", vA).put("b", vB).put("x", vX).put("y", vY)
                .put("dpad_up", vDpadUp).put("dpad_down", vDpadDown)
                .put("dpad_left", vDpadLeft).put("dpad_right", vDpadRight)
                .put("left_bumper", vLeftBumper)
                .put("right_bumper", vRightBumper)
                .put("left_stick_button", vLeftStickButton)
                .put("right_stick_button", vRightStickButton)
                .put("start", vStart).put("back", vBack)
                .put("guide", vGuide)
                .put("active", isActive())
                .build();
    }

    /** JSON of a (merged) gamepad's visible state. */
    public static String stateJson(Gamepad pad) {
        if (pad == null) return "null";
        return Json.obj()
                .put("left_stick_x", pad.left_stick_x)
                .put("left_stick_y", pad.left_stick_y)
                .put("right_stick_x", pad.right_stick_x)
                .put("right_stick_y", pad.right_stick_y)
                .put("left_trigger", pad.left_trigger)
                .put("right_trigger", pad.right_trigger)
                .put("a", pad.a).put("b", pad.b)
                .put("x", pad.x).put("y", pad.y)
                .put("dpad_up", pad.dpad_up).put("dpad_down", pad.dpad_down)
                .put("dpad_left", pad.dpad_left)
                .put("dpad_right", pad.dpad_right)
                .put("left_bumper", pad.left_bumper)
                .put("right_bumper", pad.right_bumper)
                .put("left_stick_button", pad.left_stick_button)
                .put("right_stick_button", pad.right_stick_button)
                .put("start", pad.start).put("back", pad.back)
                .put("guide", pad.guide)
                .put("atRest", pad.atRest())
                .build();
    }
}
