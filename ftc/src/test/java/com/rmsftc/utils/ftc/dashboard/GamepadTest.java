package com.rmsftc.utils.ftc.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.LinearOpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.hardware.Gamepad;
import com.rmsftc.utils.ftc.dashboard.pages.DriverStationPage;
import com.rmsftc.utils.ftc.dashboard.pages.GamepadPage;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

/**
 * VirtualGamepad complete takeover + GamepadPage opt-in/install/auto-release.
 * The fake OpMode stands in for the SDK: tests copy "physical"
 * data into opMode.gamepad1 exactly like the event loop does.
 */
class GamepadTest {

    private static OpMode fakeOpMode() {
        return new LinearOpMode() {
            @Override
            public void runOpMode() {
            }
        };
    }

    private static Request post(String path, String body) {
        return new Request("POST", path, Collections.emptyMap(),
                Collections.emptyMap(), body);
    }

    private static Request get(String path) {
        return new Request("GET", path, Collections.emptyMap(),
                Collections.emptyMap(), "");
    }

    @Test
    void virtualCompletelyTakesOverPhysicalOnCopy() {
        VirtualGamepad virtual = new VirtualGamepad();
        virtual.setSticks(-1, 0, 0, 0);
        virtual.setButton("b", true);
        virtual.setTriggers(0, 0.3);

        Gamepad physical = new Gamepad();
        physical.left_stick_x = 0.5f;
        physical.left_stick_y = -0.25f;
        physical.right_stick_x = 0.9f;
        physical.a = true;
        physical.dpad_up = true;
        physical.left_bumper = true;
        physical.left_trigger = 0.9f;
        physical.right_trigger = 0.8f;
        physical.touchpad = true;
        physical.touchpad_finger_1 = true;
        physical.touchpad_finger_1_x = 0.5f;
        physical.id = 7;

        // SDK path: copy physical into the swapped-in instance.
        // Browser state replaces every input; physical is ignored.
        virtual.copy(physical);
        assertEquals(-1f, virtual.left_stick_x, 1e-6);
        assertEquals(0f, virtual.left_stick_y, 1e-6,
                "centered browser axis reads 0, physical ignored");
        assertEquals(0f, virtual.right_stick_x, 1e-6);
        assertFalse(virtual.a, "physical button ignored");
        assertTrue(virtual.b, "browser button present");
        assertTrue(virtual.circle, "PS alias mirrors b");
        assertFalse(virtual.dpad_up);
        assertFalse(virtual.left_bumper);
        assertEquals(0f, virtual.left_trigger, 1e-6);
        assertEquals(0.3f, virtual.right_trigger, 1e-6,
                "browser trigger replaces, no max with physical");
        assertFalse(virtual.touchpad, "physical touchpad must not leak");
        assertFalse(virtual.touchpad_finger_1);
        assertEquals(0f, virtual.touchpad_finger_1_x, 1e-6);
        assertEquals(7, virtual.id, "identity metadata kept");

        virtual.clear();
        virtual.copy(physical);
        assertTrue(virtual.atRest(),
                "cleared browser state reads at rest, physical still ignored");
        assertFalse(virtual.isActive());
    }

    @Test
    void pollTakeoverApiAndClamping() {
        VirtualGamepad virtual = new VirtualGamepad();
        virtual.setSticks(2, -2, Double.NaN, 0.5);
        virtual.setTriggers(-1, 2);
        Gamepad scratch = new Gamepad();
        scratch.y = true;
        scratch.dpad_down = true;
        virtual.applyTo(scratch);
        assertFalse(scratch.y, "applyTo replaces, physical discarded");
        assertFalse(scratch.dpad_down);
        assertEquals(1f, scratch.left_stick_x, 1e-6);
        assertEquals(-1f, scratch.left_stick_y, 1e-6);
        assertEquals(0f, scratch.right_stick_x, 1e-6);
        assertEquals(0f, scratch.left_trigger, 1e-6);
        assertEquals(1f, scratch.right_trigger, 1e-6);
        assertFalse(virtual.setButton("nope", true));
        assertTrue(virtual.setButton("dpad_up", true));
    }

    @Test
    void controlIsOptInAndInstallsAndRestores() {
        OpMode opMode = fakeOpMode();
        Gamepad original1 = opMode.gamepad1;
        Gamepad original2 = opMode.gamepad2;
        GamepadPage page = new GamepadPage(() -> opMode);

        // Input before opt-in is refused, nothing swapped.
        Response refused = page.onApi(post("/input",
                "{\"pad\":1,\"a\":true}"));
        assertEquals(409, refused.status());
        assertSame(original1, opMode.gamepad1);
        assertFalse(page.isControlEnabled());

        Response enabled = page.onApi(post("/control",
                "{\"enabled\":true}"));
        assertEquals(200, enabled.status());
        assertTrue(page.isControlEnabled());
        assertTrue(page.isInstalled());
        assertSame(page.virtualGamepad1(), opMode.gamepad1);
        assertSame(page.virtualGamepad2(), opMode.gamepad2);

        // Browser input takes over through the SDK copy path:
        // physical stick/button must not show through.
        page.onApi(post("/input",
                "{\"pad\":1,\"left_stick_x\":-1,\"left_stick_y\":0,"
                        + "\"right_stick_x\":0,\"right_stick_y\":0,"
                        + "\"b\":true}"));
        Gamepad physical = new Gamepad();
        physical.left_stick_x = 0.5f;
        physical.a = true;
        opMode.gamepad1.copy(physical);
        assertEquals(-1f, opMode.gamepad1.left_stick_x, 1e-6);
        assertTrue(opMode.gamepad1.b);
        assertFalse(opMode.gamepad1.a, "physical ignored while LIVE");

        // Data shows browser state + control status.
        String data = page.onApi(get("/data")).body();
        assertTrue(data.contains("\"enabled\":true"), data);
        assertTrue(data.contains("\"installed\":true"), data);

        page.onApi(post("/control", "{\"enabled\":false}"));
        assertFalse(page.isControlEnabled());
        assertFalse(page.isInstalled());
        assertSame(original1, opMode.gamepad1);
        assertSame(original2, opMode.gamepad2);
        assertFalse(page.virtualGamepad1().isActive());
    }

    @Test
    void autoReleaseOnBrowserSilenceAndOpModeStop()
            throws Exception {
        AtomicReference<OpMode> active =
                new AtomicReference<OpMode>(fakeOpMode());
        GamepadPage page = new GamepadPage(active::get);
        page.onAttach();
        try {
            page.setControlEnabled(true);
            page.onApi(post("/input",
                    "{\"pad\":1,\"left_stick_x\":1,\"left_stick_y\":0,"
                            + "\"right_stick_x\":0,\"right_stick_y\":0}"));
            assertTrue(page.virtualGamepad1().isActive());

            // No heartbeat: watchdog disables control and
            // restores the physical pads after the timeout
            // (complete takeover must not strand them ignored).
            long deadline = System.currentTimeMillis()
                    + GamepadPage.INPUT_TIMEOUT_MS + 3000;
            while (page.isControlEnabled()
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(100);
            }
            assertFalse(page.isControlEnabled(),
                    "silence auto-releases control");
            assertFalse(page.isInstalled());
            assertFalse(page.virtualGamepad1().isActive());
            assertFalse(active.get().gamepad1 instanceof VirtualGamepad,
                    "original instance restored on silence");

            // OpMode stops: uninstall + restore.
            page.setControlEnabled(true);
            OpMode stopped = active.get();
            page.onApi(post("/input",
                    "{\"pad\":1,\"a\":true}"));
            active.set(null);
            deadline = System.currentTimeMillis() + 3000;
            while (page.isInstalled()
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(100);
            }
            assertFalse(page.isInstalled());
            assertFalse(stopped.gamepad1 instanceof VirtualGamepad);
            assertFalse(page.isControlEnabled(),
                    "OpMode stop auto-releases control, not just "
                            + "the install");

            // Armed with no OpMode: installs into the first one
            // that becomes active...
            page.setControlEnabled(true);
            OpMode next = fakeOpMode();
            active.set(next);
            deadline = System.currentTimeMillis() + 3000;
            while (!page.isInstalled()
                    && System.currentTimeMillis() < deadline) {
                page.onApi(post("/input", "{\"pad\":1,\"a\":false}"));
                Thread.sleep(100);
            }
            assertTrue(page.isInstalled());
            assertSame(page.virtualGamepad1(), next.gamepad1);

            // ...but does not follow into a replacement OpMode.
            OpMode replacement = fakeOpMode();
            active.set(replacement);
            deadline = System.currentTimeMillis() + 3000;
            while (page.isControlEnabled()
                    && System.currentTimeMillis() < deadline) {
                page.onApi(post("/input", "{\"pad\":1,\"a\":false}"));
                Thread.sleep(100);
            }
            assertFalse(page.isControlEnabled(),
                    "OpMode change auto-releases control");
            assertFalse(page.isInstalled());
            assertFalse(replacement.gamepad1 instanceof VirtualGamepad,
                    "control must not follow into the next OpMode");
            assertFalse(next.gamepad1 instanceof VirtualGamepad,
                    "original pads restored on change");
        } finally {
            page.onDetach();
        }
        assertFalse(page.isControlEnabled());
    }

    @Test
    void driverStationIncludesGamepadPanelFullWidth() {
        DriverStationPage station = new DriverStationPage();
        assertTrue(DriverStationPage.PANEL_IDS.contains("gamepad"));
        PanelPageGroup.Placement gamepad = station.placementOf("gamepad");
        assertEquals(3, gamepad.row());
        assertEquals(0, gamepad.column());
        assertEquals(2, gamepad.columnSpan());
        assertEquals(200, station.onApi(get(
                "/api/page/driverstation/gamepad/data")).status());
        String js = DashboardAssets.js();
        assertTrue(js.contains("renderGamepad"), "gamepad renderer");
        assertTrue(js.contains("BROWSER CONTROL LIVE"), "live banner");
        assertTrue(js.contains("Enable browser control"), "opt-in");
    }

    @Test
    void edgeDetectionTracksBrowserNotPhysical() {
        VirtualGamepad virtual = new VirtualGamepad();
        Gamepad physical = new Gamepad();

        // Physical press must not leak an edge: browser A is up.
        physical.a = true;
        virtual.copy(physical);
        assertFalse(virtual.a);
        assertFalse(virtual.aWasPressed(),
                "physical edge leaked through complete takeover");

        // Browser press reports exactly one was-pressed edge.
        virtual.setButton("a", true);
        physical.a = false;
        virtual.copy(physical);
        assertTrue(virtual.a);
        assertTrue(virtual.aWasPressed(), "browser press edge");
        virtual.copy(physical);
        assertFalse(virtual.aWasPressed(), "held: no repeat edge");

        // Browser release reports was-released.
        virtual.setButton("a", false);
        virtual.copy(physical);
        assertTrue(virtual.aWasReleased(), "browser release edge");

        // Poll API refreshes scratch edge detection too.
        Gamepad scratch = new Gamepad();
        virtual.setButton("a", true);
        virtual.applyTo(scratch);
        assertTrue(scratch.aWasPressed());
        virtual.applyTo(scratch);
        assertFalse(scratch.aWasPressed(), "held: no repeat edge");

        // Trigger-pressed respects the pad's own threshold.
        virtual.setButton("a", false);
        virtual.setTriggers(0.3, 0.3);
        virtual.setTriggerThreshold(0.5f);
        virtual.copy(physical);
        assertFalse(virtual.left_trigger_pressed,
                "0.3 under a 0.5 threshold is not pressed");
        virtual.setTriggerThreshold(0.2f);
        virtual.copy(physical);
        assertTrue(virtual.left_trigger_pressed);
        assertTrue(virtual.leftTriggerWasPressed());
    }
}
