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
 * VirtualGamepad merge + GamepadPage opt-in/install/auto-release.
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
    void virtualMergesOverPhysicalOnCopy() {
        VirtualGamepad virtual = new VirtualGamepad();
        virtual.setSticks(-1, 0, 0, 0);
        virtual.setButton("b", true);
        virtual.setTriggers(0, 0.3);

        Gamepad physical = new Gamepad();
        physical.left_stick_x = 0.5f;
        physical.left_stick_y = -0.25f;
        physical.a = true;
        physical.right_trigger = 0.8f;

        // SDK path: copy physical into the swapped-in instance.
        virtual.copy(physical);
        assertEquals(-1f, virtual.left_stick_x, 1e-6,
                "deflected virtual axis wins");
        assertEquals(-0.25f, virtual.left_stick_y, 1e-6,
                "undeflected axis shows physical through");
        assertTrue(virtual.a, "physical button OR-ed");
        assertTrue(virtual.b, "virtual button OR-ed");
        assertTrue(virtual.circle, "PS alias mirrors b");
        assertEquals(0.8f, virtual.right_trigger, 1e-6,
                "trigger takes max");

        virtual.clear();
        virtual.copy(physical);
        assertEquals(0.5f, virtual.left_stick_x, 1e-6);
        assertFalse(virtual.b);
        assertFalse(virtual.isActive());
    }

    @Test
    void pollMergeApiAndClamping() {
        VirtualGamepad virtual = new VirtualGamepad();
        virtual.setSticks(2, -2, Double.NaN, 0.5);
        virtual.setTriggers(-1, 2);
        Gamepad scratch = new Gamepad();
        virtual.applyTo(scratch);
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

        // Browser input merges through the SDK copy path.
        page.onApi(post("/input",
                "{\"pad\":1,\"left_stick_x\":-1,\"left_stick_y\":0,"
                        + "\"right_stick_x\":0,\"right_stick_y\":0,"
                        + "\"b\":true}"));
        Gamepad physical = new Gamepad();
        physical.left_stick_x = 0.5f;
        opMode.gamepad1.copy(physical);
        assertEquals(-1f, opMode.gamepad1.left_stick_x, 1e-6);
        assertTrue(opMode.gamepad1.b);

        // Data shows merged state + control status.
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

            // No heartbeat: watchdog clears after the timeout.
            long deadline = System.currentTimeMillis()
                    + GamepadPage.INPUT_TIMEOUT_MS + 3000;
            while (page.virtualGamepad1().isActive()
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(100);
            }
            assertFalse(page.virtualGamepad1().isActive(),
                    "silence auto-releases");

            // OpMode stops: uninstall + restore.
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
}
