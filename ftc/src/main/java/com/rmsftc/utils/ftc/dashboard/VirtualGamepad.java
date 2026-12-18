package com.rmsftc.utils.ftc.dashboard;

import com.qualcomm.robotcore.hardware.Gamepad;

/**
 * A browser-driven gamepad that completely takes over a real one.
 *
 * <p>How injection works: the SDK copies Driver Station data
 * <em>into</em> the active OpMode's {@code gamepad1}/{@code gamepad2}
 * instances — iterative OpModes in {@code internalPreUserCode}
 * before each {@code loop()}, {@code LinearOpMode} as each packet
 * arrives — by calling {@link Gamepad#copy(Gamepad)}, which is
 * public and non-final. So a {@code VirtualGamepad} swapped into
 * {@code opMode.gamepad1} receives every real update through
 * {@link #copy(Gamepad)} and <b>replaces</b> every input field
 * with the browser state before user code reads it — while
 * browser control is on, the physical gamepad is ignored
 * entirely, like telemetry injection replaces the telemetry.
 * Only identity metadata (id/type/timestamp) is taken from the
 * physical pad. No SDK fork, no reflection.
 *
 * <p>Takeover rules: sticks, triggers, buttons, dpad, and
 * touchpad all read exactly what the browser sent; a centered
 * browser stick reads 0 even if the physical stick is held
 * over. {@link #clear()} centers/releases the browser state
 * (the pad then reads at rest); restoring the original
 * instance — {@code GamepadPage} does this on disable,
 * silence, or OpMode stop — hands control back to the
 * physical gamepad.
 *
 * <p>Poll API for code that would rather not swap instances:
 * keep the {@code VirtualGamepad}, call
 * {@link #applyTo(Gamepad)} on a scratch {@code Gamepad} each
 * loop, and read the scratch; it likewise replaces every
 * input field on the target.
 *
 * <p>Honest limits: rumble/LED calls on a swapped-in instance
 * queue on the virtual pad, not the physical one; edge detection
 * ({@code aWasPressed()} etc.) sees the browser state, which is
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

    /**
     * SDK entry point: keep identity metadata from the real
     * update, replace every input with the browser state.
     *
     * <p>Deliberately does <b>not</b> {@code super.copy(real)}
     * first: the SDK's copy recomputes edge detection
     * ({@code aWasPressed()} etc.) from the copied values, so
     * copying the physical pad first would leak physical
     * press/release edges into user code even though every
     * field then reads as browser state. Instead the browser
     * fields are written directly and {@code super.copy(this)}
     * runs the SDK's own serialization round-trip on them,
     * which recomputes aliases, trigger-pressed (against this
     * pad's trigger threshold), and edge detection from the
     * browser state exactly once per update.
     */
    @Override
    public void copy(Gamepad real) {
        if (real != null && real != this) {
            id = real.id;
            timestamp = real.timestamp;
            type = real.type;
            if (real.getUser() != null) setUser(real.getUser());
        }
        writeFields(this);
        super.copy(this);
    }

    /**
     * Replace every input field on {@code target} with the
     * browser state (complete takeover; physical input on the
     * target is discarded, identity metadata is kept), and
     * refresh the target's edge detection from the browser
     * state so {@code aWasPressed()} etc. track the browser,
     * not whatever the target held before.
     */
    public void applyTo(Gamepad target) {
        writeFields(target);
        // Self-copy runs the SDK round-trip that recomputes
        // edge detection. A VirtualGamepad target would treat
        // the copy as a physical update and substitute its own
        // browser state, so skip the refresh there.
        if (!(target instanceof VirtualGamepad)) {
            target.copy(target);
        }
    }

    private void writeFields(Gamepad target) {
        target.left_stick_x = vLeftX;
        target.left_stick_y = vLeftY;
        target.right_stick_x = vRightX;
        target.right_stick_y = vRightY;
        target.left_trigger = vLeftTrigger;
        target.right_trigger = vRightTrigger;
        float threshold = target.getTriggerThreshold();
        target.left_trigger_pressed = vLeftTrigger > threshold;
        target.right_trigger_pressed = vRightTrigger > threshold;
        target.a = vA;
        target.b = vB;
        target.x = vX;
        target.y = vY;
        target.dpad_up = vDpadUp;
        target.dpad_down = vDpadDown;
        target.dpad_left = vDpadLeft;
        target.dpad_right = vDpadRight;
        target.left_bumper = vLeftBumper;
        target.right_bumper = vRightBumper;
        target.left_stick_button = vLeftStickButton;
        target.right_stick_button = vRightStickButton;
        target.start = vStart;
        target.back = vBack;
        target.guide = vGuide;
        // PS4/PS5 aliases mirror the Xbox names.
        target.cross = vA;
        target.circle = vB;
        target.square = vX;
        target.triangle = vY;
        target.share = vBack;
        target.options = vStart;
        target.ps = vGuide;
        // No browser touchpad: physical touch must not leak.
        target.touchpad = false;
        target.touchpad_finger_1 = false;
        target.touchpad_finger_2 = false;
        target.touchpad_finger_1_x = 0f;
        target.touchpad_finger_1_y = 0f;
        target.touchpad_finger_2_x = 0f;
        target.touchpad_finger_2_y = 0f;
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

    /** Release every virtual control (pad reads at rest until
     *  the original instance is restored). */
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

    /** JSON of a gamepad's visible state. */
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
