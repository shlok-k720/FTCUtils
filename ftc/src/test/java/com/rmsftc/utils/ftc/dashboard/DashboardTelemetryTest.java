package com.rmsftc.utils.ftc.dashboard;

import org.firstinspires.ftc.robotcore.external.Func;
import org.firstinspires.ftc.robotcore.external.Telemetry;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DashboardTelemetryTest {

    @Test
    void directCaptureSnapshotsOnUpdate() {
        DashboardTelemetry telemetry = new DashboardTelemetry();
        telemetry.addData("rpm", 3200);
        telemetry.addData("mode", "AUTO");
        telemetry.addLine("ready");

        // Before any update(), lines() serves the pending data.
        assertEquals("3200", telemetry.lines().get("rpm"));

        assertTrue(telemetry.update());
        assertEquals("3200", telemetry.lines().get("rpm"));
        assertEquals("ready", telemetry.plainLines().get(0));

        // Auto-clear: next frame replaces the snapshot wholesale.
        telemetry.addData("rpm", 100);
        telemetry.update();
        assertEquals("100", telemetry.lines().get("rpm"));
        assertEquals(1, telemetry.lines().size());
        assertTrue(telemetry.plainLines().isEmpty());
    }

    @Test
    void formatAndJson() {
        DashboardTelemetry telemetry = new DashboardTelemetry();
        telemetry.addData("power", "%.2f", 0.5);
        telemetry.addData("quote", "say \"hi\"");
        telemetry.addLine("done");
        telemetry.update();

        assertEquals("0.50", telemetry.lines().get("power"));
        String json = telemetry.toJson();
        assertTrue(json.contains("\"power\":\"0.50\""), json);
        assertTrue(json.contains("\"quote\":\"say \\\"hi\\\"\""), json);
        assertTrue(json.contains("\"lines\":[\"done\"]"), json);
    }

    /** A fake real telemetry recording the calls forwarded to it. */
    private static Telemetry fakeReal(List<String> calls) {
        return (Telemetry) Proxy.newProxyInstance(
                DashboardTelemetryTest.class.getClassLoader(),
                new Class<?>[]{Telemetry.class},
                (proxy, method, args) -> {
                    calls.add(method.getName());
                    if (method.getReturnType() == boolean.class) return true;
                    if (method.getReturnType() == int.class) return 0;
                    if (method.getReturnType() == String.class) return "";
                    return null;
                });
    }

    @Test
    void wrapCapturesAndForwards() {
        List<String> forwarded = new ArrayList<>();
        DashboardTelemetry capture = new DashboardTelemetry();
        Telemetry telemetry = capture.wrap(fakeReal(forwarded));

        telemetry.addData("rpm", 3200);
        telemetry.addData("amps", "%.1f", 4.25);
        telemetry.addData("volts", (Func<Double>) () -> 12.5);
        telemetry.addLine("ready");
        assertTrue(telemetry.update());

        assertEquals("3200", capture.lines().get("rpm"));
        assertEquals("4.3", capture.lines().get("amps"));
        assertEquals("12.5", capture.lines().get("volts"));
        assertEquals("ready", capture.plainLines().get(0));
        // isAutoClear (synced at wrap) + 3 addData + addLine + update.
        assertEquals(6, forwarded.size());
        assertEquals("isAutoClear", forwarded.get(0));
        assertEquals("update", forwarded.get(5));

        telemetry.clear();
        telemetry.update();
        assertTrue(capture.lines().isEmpty());
    }

    @Test
    void captureOnlyTelemetry() {
        DashboardTelemetry capture = new DashboardTelemetry();
        Telemetry telemetry = capture.asTelemetry();
        telemetry.addData("x", 1);
        telemetry.addLine("hi");
        assertTrue(telemetry.update());
        assertEquals("1", capture.lines().get("x"));
        assertEquals("hi", capture.plainLines().get(0));
    }

    @Test
    void captureOnlyLogIsNoOpNotNull() {
        DashboardTelemetry capture = new DashboardTelemetry();
        Telemetry telemetry = capture.asTelemetry();
        // Must not NPE: capture-only log() is a no-op Log.
        telemetry.log().add("hello");
        telemetry.log().add("value %d", 3);
        telemetry.log().setCapacity(10);
        telemetry.log().clear();
        org.junit.jupiter.api.Assertions.assertNotNull(
                telemetry.log().getDisplayOrder());
    }
}
