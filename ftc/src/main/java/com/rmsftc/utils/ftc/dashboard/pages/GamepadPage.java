package com.rmsftc.utils.ftc.dashboard.pages;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;
import com.qualcomm.robotcore.hardware.Gamepad;
import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;
import com.rmsftc.utils.ftc.dashboard.VirtualGamepad;
import com.rmsftc.utils.ftc.utils.Hooks;
import com.rmsftc.utils.logger.Logger;

import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Live gamepad viewer + opt-in browser control.
 *
 * <p>Viewing is always on: the panel shows the active OpMode's
 * {@code gamepad1}/{@code gamepad2} state (sticks, triggers,
 * buttons, dpad). <b>Control is opt-in</b>: nothing is injected
 * until a browser explicitly enables it, the panel shows a clear
 * "browser control LIVE" indicator while it is on, and it
 * auto-releases — virtual sticks/buttons cleared, original
 * gamepad instances restored — when the browser stops sending
 * input for {@value #INPUT_TIMEOUT_MS} ms (tab closed, Wi-Fi
 * dropped), when the OpMode stops/changes, or when the page is
 * detached.
 *
 * <p>Injection swaps a {@link VirtualGamepad} into the active
 * OpMode's {@code gamepad1}/{@code gamepad2} fields; the SDK's
 * own {@code copy()} updates then have every input field
 * replaced by the browser state — <b>complete takeover</b>, the
 * physical gamepads are ignored entirely while control is on,
 * like telemetry injection (see {@link VirtualGamepad} for the
 * mechanism and its honest limits). Code that captured
 * {@code gamepad1}
 * into its own field at init will not see browser input.
 *
 * <p>API (nested under the group when in DriverStation):
 * <ul>
 *   <li>{@code GET .../gamepad/data} — both pads' visible state,
 *       virtual overlays, control status</li>
 *   <li>{@code POST .../gamepad/control {"enabled":true|false}}</li>
 *   <li>{@code POST .../gamepad/input {"pad":1, sticks/triggers/
 *       buttons...}} — also the heartbeat; ignored (409) while
 *       control is off</li>
 *   <li>{@code POST .../gamepad/release} — clear overlays now</li>
 * </ul>
 *
 * <p>Check the current FTC game manual and event rules before
 * enabling browser control anywhere near a competition; this is
 * a pit/practice helper and the safe default is off.
 */
public class GamepadPage extends Page {

    /** Browser silence after which virtual input auto-releases. */
    public static final long INPUT_TIMEOUT_MS = 1000;

    private final Supplier<OpMode> activeOpMode;
    private final VirtualGamepad virtual1 = new VirtualGamepad();
    private final VirtualGamepad virtual2 = new VirtualGamepad();

    private final Object lock = new Object();
    private boolean controlEnabled;
    private OpMode installedInto;
    private Gamepad original1;
    private Gamepad original2;
    private volatile boolean attached;
    private Thread watchdog;

    /** Real robot: active OpMode via {@link Hooks}. */
    public GamepadPage() {
        this(GamepadPage::activeFromHooks);
    }

    /**
     * Simulator/test seam: supply the "active OpMode" whose
     * gamepad fields get swapped. The supplier may return null
     * when nothing is running.
     */
    public GamepadPage(Supplier<OpMode> activeOpMode) {
        this.activeOpMode = activeOpMode;
    }

    private static OpMode activeFromHooks() {
        OpModeManagerImpl manager = Hooks.getOpModeManager();
        if (manager == null) return null;
        OpMode active = manager.getActiveOpMode();
        if (active == null
                || OpModeManagerImpl.DEFAULT_OP_MODE_NAME.equals(
                        manager.getActiveOpModeName())) {
            return null;
        }
        return active;
    }

    @Override
    public String id() {
        return "gamepad";
    }

    @Override
    public String title() {
        return "Gamepads";
    }

    @Override
    public String description() {
        return "Live gamepad state; opt-in browser control.";
    }

    @Override
    public int order() {
        return 60;
    }

    /** The virtual pads (poll API, see {@link VirtualGamepad}). */
    public VirtualGamepad virtualGamepad1() {
        return virtual1;
    }

    public VirtualGamepad virtualGamepad2() {
        return virtual2;
    }

    public boolean isControlEnabled() {
        synchronized (lock) {
            return controlEnabled;
        }
    }

    /** True while virtual pads are swapped into an OpMode. */
    public boolean isInstalled() {
        synchronized (lock) {
            return installedInto != null;
        }
    }

    @Override
    public void onAttach() {
        // Idempotent (Page contract): re-attach must not leak
        // a second watchdog thread.
        synchronized (lock) {
            attached = true;
            if (watchdog != null && watchdog.isAlive()) return;
            watchdog = new Thread(this::watch,
                    "utildash-gamepad-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
        }
    }

    @Override
    public void onDetach() {
        attached = false;
        setControlEnabled(false);
        Thread thread = watchdog;
        watchdog = null;
        if (thread != null) thread.interrupt();
    }

    /**
     * Enable/disable browser control. Enabling installs the
     * virtual pads into the active OpMode, or arms control so
     * it installs into the first OpMode that becomes active;
     * once installed, an OpMode stop/change auto-releases
     * control (it does not follow into the next OpMode).
     * Disabling releases all virtual input and restores the
     * original instances.
     */
    public void setControlEnabled(boolean enabled) {
        synchronized (lock) {
            controlEnabled = enabled;
            if (enabled) {
                virtual1.heartbeat();
                virtual2.heartbeat();
                installLocked();
            } else {
                uninstallLocked();
                virtual1.clear();
                virtual2.clear();
            }
        }
        Logger.info("UtilDashboard", "browser gamepad control "
                + (enabled ? "ENABLED" : "disabled"));
    }

    private void installLocked() {
        OpMode active = safeActive();
        if (active == null || active == installedInto) return;
        uninstallLocked();
        original1 = active.gamepad1;
        original2 = active.gamepad2;
        // Complete takeover starts from the browser state
        // (at rest until the browser sends input) — seeding
        // from the physical pads would leak their input in.
        virtual1.clear();
        virtual2.clear();
        if (original1 != null) virtual1.copy(original1);
        if (original2 != null) virtual2.copy(original2);
        active.gamepad1 = virtual1;
        active.gamepad2 = virtual2;
        installedInto = active;
    }

    private void uninstallLocked() {
        OpMode installed = installedInto;
        if (installed == null) return;
        // Restore only if our pads are still the installed ones;
        // never clobber a newer swap by someone else.
        // Originals may be null (LinearOpMode pads are assigned
        // by the SDK later); restoring null is restoring truth.
        if (installed.gamepad1 == virtual1) {
            installed.gamepad1 = original1;
        }
        if (installed.gamepad2 == virtual2) {
            installed.gamepad2 = original2;
        }
        installedInto = null;
        original1 = null;
        original2 = null;
    }

    private OpMode safeActive() {
        try {
            return activeOpMode == null ? null : activeOpMode.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void watch() {
        while (attached) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                return;
            }
            synchronized (lock) {
                if (!controlEnabled) continue;
                long now = System.currentTimeMillis();
                boolean stale = now - Math.max(virtual1.lastInputMs(),
                        virtual2.lastInputMs()) > INPUT_TIMEOUT_MS;
                if (stale) {
                    // Browser went quiet: complete takeover must
                    // not leave the physical pads ignored (or a
                    // deflection latched), so disable control and
                    // restore the original instances outright.
                    controlEnabled = false;
                    uninstallLocked();
                    virtual1.clear();
                    virtual2.clear();
                    Logger.warn("UtilDashboard",
                            "browser gamepad input timed out; "
                                    + "control released to physical pads");
                    continue;
                }
                OpMode active = safeActive();
                if (installedInto != null && active != installedInto) {
                    // The OpMode we took over stopped or was
                    // replaced: auto-release outright. Control
                    // must not silently follow into the next
                    // OpMode — the browser re-enables explicitly.
                    // (Armed-but-never-installed control below
                    // still installs into the first active OpMode.)
                    controlEnabled = false;
                    uninstallLocked();
                    virtual1.clear();
                    virtual2.clear();
                    Logger.warn("UtilDashboard",
                            "OpMode stopped/changed; browser "
                                    + "gamepad control released");
                } else if (active != null && installedInto == null) {
                    installLocked();
                }
            }
        }
    }

    /** Visible pad state: installed virtual (browser) or physical. */
    private Gamepad visiblePad(int which) {
        synchronized (lock) {
            if (installedInto != null) {
                return which == 1 ? virtual1 : virtual2;
            }
        }
        OpMode active = safeActive();
        if (active == null) return null;
        return which == 1 ? active.gamepad1 : active.gamepad2;
    }

    public String dataJson() {
        boolean enabled;
        boolean installed;
        synchronized (lock) {
            enabled = controlEnabled;
            installed = installedInto != null;
        }
        return Json.obj()
                .putRaw("gamepad1",
                        VirtualGamepad.stateJson(visiblePad(1)))
                .putRaw("gamepad2",
                        VirtualGamepad.stateJson(visiblePad(2)))
                .putRaw("virtual1", virtual1.overlayJson())
                .putRaw("virtual2", virtual2.overlayJson())
                .putRaw("control", Json.obj()
                        .put("enabled", enabled)
                        .put("installed", installed)
                        .put("opModeActive", safeActive() != null)
                        .build())
                .build();
    }

    @Override
    public Response onApi(Request request) {
        String route = route(request);
        if (route.isEmpty() || "data".equals(route)) {
            return Response.json(dataJson());
        }
        if (!"POST".equalsIgnoreCase(request.method())) {
            return Response.notFound();
        }
        if ("control".equals(route)) {
            boolean enabled = Json.getBoolean(
                    request.body, "enabled", false);
            setControlEnabled(enabled);
            return Response.json(dataJson());
        }
        if ("release".equals(route)) {
            virtual1.clear();
            virtual2.clear();
            return Response.json(dataJson());
        }
        if ("input".equals(route)) {
            if (!isControlEnabled()) {
                return Response.json(409, Json.obj()
                        .put("error", "browser control is off; "
                                + "enable it first")
                        .build());
            }
            applyInput(request.body);
            return Response.json(dataJson());
        }
        return Response.notFound();
    }

    private void applyInput(String body) {
        Map<String, String> fields = Json.parseFlat(body);
        int pad = (int) Json.getDouble(body, "pad", 1);
        VirtualGamepad target = pad == 2 ? virtual2 : virtual1;
        if (fields.containsKey("left_stick_x")
                || fields.containsKey("right_stick_x")) {
            target.setSticks(
                    Json.getDouble(body, "left_stick_x", 0),
                    Json.getDouble(body, "left_stick_y", 0),
                    Json.getDouble(body, "right_stick_x", 0),
                    Json.getDouble(body, "right_stick_y", 0));
        }
        if (fields.containsKey("left_trigger")
                || fields.containsKey("right_trigger")) {
            target.setTriggers(
                    Json.getDouble(body, "left_trigger", 0),
                    Json.getDouble(body, "right_trigger", 0));
        }
        String[] buttons = {"a", "b", "x", "y", "dpad_up", "dpad_down",
                "dpad_left", "dpad_right", "left_bumper", "right_bumper",
                "left_stick_button", "right_stick_button",
                "start", "back", "guide"};
        for (String button : buttons) {
            if (fields.containsKey(button)) {
                target.setButton(button,
                        Json.getBoolean(body, button, false));
            }
        }
        target.heartbeat();
        // Keep the other pad's heartbeat fresh too: one browser
        // drives both, silence means disconnect for both.
        (pad == 2 ? virtual1 : virtual2).heartbeat();
    }

    @Override
    public void onMessage(String message) {
        // Input goes through the HTTP API (request/response keeps
        // the heartbeat honest); nothing over WebSocket.
    }

    /** Last path segment, lower-cased; "" for the page root. */
    private static String route(Request request) {
        if (request == null || request.path() == null) return "";
        String path = request.path();
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        while (path.startsWith("/")) path = path.substring(1);
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        int slash = path.lastIndexOf('/');
        if (slash >= 0) path = path.substring(slash + 1);
        String route = path.toLowerCase(Locale.ROOT);
        return "gamepad".equals(route) ? "" : route;
    }
}
