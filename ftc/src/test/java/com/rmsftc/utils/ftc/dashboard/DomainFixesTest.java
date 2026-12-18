package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.ftc.dashboard.pages.LogcatPage;
import com.rmsftc.utils.logger.Logger;
import org.firstinspires.ftc.robotcore.external.Telemetry;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression tests for the dashboard domain findings: config
 * conversion/registration/API safety, graph ordering/caps, page
 * detach lifecycle, and telemetry update ordering.
 */
class DomainFixesTest {

    private static Request request(String method, String path,
                                   Map<String, String> query, String body) {
        return new Request(method, path, query,
                Collections.<String, String>emptyMap(), body);
    }

    private static Request post(String path, String body) {
        return request("POST", path,
                Collections.<String, String>emptyMap(), body);
    }

    // ------------------------------------------------------------------
    // ConfigRegistry conversion
    // ------------------------------------------------------------------

    @Test
    void nonFiniteWritesRejected() {
        double[] rpm = {3200};
        float[] gain = {1f};
        double[][] arr = {{1, 2}};
        ConfigRegistry registry = new ConfigRegistry()
                .registerDouble("G", "rpm", () -> rpm[0], v -> rpm[0] = v)
                .register("G", "gain", () -> gain[0],
                        v -> gain[0] = (Float) v, float.class)
                .register("G", "arr", () -> arr[0],
                        v -> arr[0] = (double[]) v, double[].class);

        for (String bad : new String[]{"NaN", "Infinity", "-Infinity", "1e999"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> registry.setValue("G", "rpm", bad), bad);
            assertThrows(IllegalArgumentException.class,
                    () -> registry.setValue("G", "gain", bad), bad);
        }
        assertEquals(3200, rpm[0], 1e-9);
        assertEquals(1f, gain[0], 1e-9);

        // Entry.set(Object) and array elements are rejected too.
        assertThrows(IllegalArgumentException.class,
                () -> registry.find("G", "rpm").set(Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> registry.setValue("G", "arr", "[1, NaN]"));
        assertThrows(IllegalArgumentException.class,
                () -> registry.find("G", "arr").set(new double[]{1, Double.POSITIVE_INFINITY}));
    }

    @Test
    void overflowClampsToTypeRangeInsteadOfWrapping() {
        assertEquals(Integer.MAX_VALUE,
                ConfigRegistry.convert("999999999999", int.class, Double.NaN, Double.NaN));
        assertEquals(Integer.MIN_VALUE,
                ConfigRegistry.convert("-999999999999", int.class, Double.NaN, Double.NaN));
        assertEquals(Short.MAX_VALUE,
                ConfigRegistry.convert("100000", short.class, Double.NaN, Double.NaN));
        assertEquals(Byte.MIN_VALUE,
                ConfigRegistry.convert("-1000", byte.class, Double.NaN, Double.NaN));
        assertEquals(Long.MAX_VALUE,
                ConfigRegistry.convert("99999999999999999999999", long.class,
                        Double.NaN, Double.NaN));
        // Finite double, overflows float: saturates, never Infinity.
        assertEquals(Float.MAX_VALUE,
                ConfigRegistry.convert("1e40", float.class, Double.NaN, Double.NaN));
        assertEquals(-Float.MAX_VALUE,
                ConfigRegistry.convert("-1e40", float.class, Double.NaN, Double.NaN));
    }

    @Test
    void integerBoundsUseCeilAndFloor() {
        // max 5.5: 5.6 rounds to 6 but must land on floor(5.5) = 5.
        assertEquals(5, ConfigRegistry.convert("5.6", int.class, Double.NaN, 5.5));
        assertEquals(5, ConfigRegistry.convert("99", int.class, Double.NaN, 5.5));
        // min 0.5: 0.4 rounds to 0 but must land on ceil(0.5) = 1.
        assertEquals(1, ConfigRegistry.convert("0.4", int.class, 0.5, Double.NaN));
        assertEquals(-1, ConfigRegistry.convert("-0.4", int.class, Double.NaN, -0.5));
        // Rounding itself is unchanged inside the bounds.
        assertEquals(8, ConfigRegistry.convert("7.6", int.class, 0, 100));
        assertEquals(-7, ConfigRegistry.convert("-7.5", int.class, -100, 100));
    }

    @Test
    void longPrecisionPreserved() {
        long big = 9007199254740993L; // 2^53 + 1: not representable as double
        assertEquals(big, ConfigRegistry.convert(
                "9007199254740993", long.class, Double.NaN, Double.NaN));
        assertEquals(-big, ConfigRegistry.convert(
                "-9007199254740993", long.class, Double.NaN, Double.NaN));

        long[] value = {0};
        ConfigRegistry registry = new ConfigRegistry().register(
                "G", "big", () -> value[0], v -> value[0] = (Long) v, long.class);
        assertTrue(registry.setValue("G", "big", "9007199254740993"));
        assertEquals(big, value[0]);
        // And the JSON read-back keeps every digit.
        assertTrue(registry.toJson().contains("9007199254740993"), registry.toJson());
    }

    @Test
    void registrationValidatesBoundsAndType() {
        ConfigRegistry registry = new ConfigRegistry();
        assertThrows(IllegalArgumentException.class, () ->
                registry.registerDouble("G", "x", () -> 0.0, v -> { }, 10, 5));
        assertThrows(IllegalArgumentException.class, () ->
                registry.register("G", "x", () -> null, v -> { }, Object.class));
        assertThrows(IllegalArgumentException.class, () ->
                registry.register("G", "x", () -> null, v -> { }, java.util.Date.class));
        // No int exists in [0.2, 0.8]; no float in [1e40, 2e40].
        assertThrows(IllegalArgumentException.class, () ->
                registry.registerInt("G", "x", () -> 0, v -> { }, 0.2, 0.8));
        assertThrows(IllegalArgumentException.class, () ->
                registry.register("G", "x", () -> 0f, v -> { }, float.class, 1e40, 2e40));
        assertEquals(0, registry.size());
        // Infinite outer bounds mean unbounded, not an error.
        registry.registerDouble("G", "ok", () -> 0.0, v -> { },
                Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
        assertEquals(1, registry.size());
        assertTrue(Double.isNaN(registry.find("G", "ok").min()));
    }

    // ------------------------------------------------------------------
    // ConfigRegistry HTTP API
    // ------------------------------------------------------------------

    @Test
    void setIsPostOnlyAndAcceptsQueryParams() {
        double[] rpm = {0};
        ConfigRegistry registry = new ConfigRegistry()
                .registerDouble("Shooter", "rpm", () -> rpm[0], v -> rpm[0] = v);

        Response get = registry.handleApi(request("GET", "/set",
                Collections.<String, String>emptyMap(),
                "{\"name\":\"rpm\",\"value\":\"100\"}"));
        assertEquals(405, get.status());
        assertEquals(0, rpm[0], 1e-9);

        // Query-param fallback (no body at all).
        Map<String, String> query = new HashMap<>();
        query.put("name", "rpm");
        query.put("value", "2500");
        Response viaQuery = registry.handleApi(request("POST", "/set", query, ""));
        assertEquals(200, viaQuery.status(), viaQuery.body());
        assertEquals(2500, rpm[0], 1e-9);

        // Body still works.
        Response viaBody = registry.handleApi(
                post("/set", "{\"group\":\"Shooter\",\"name\":\"rpm\",\"value\":\"3000\"}"));
        assertEquals(200, viaBody.status(), viaBody.body());
        assertEquals(3000, rpm[0], 1e-9);
    }

    @Test
    void ambiguousGroupLessNameIsAnError() {
        double[] a = {0};
        double[] b = {0};
        ConfigRegistry registry = new ConfigRegistry()
                .registerDouble("Shooter", "gain", () -> a[0], v -> a[0] = v)
                .registerDouble("Drive", "gain", () -> b[0], v -> b[0] = v);

        Response ambiguous = registry.handleApi(
                post("/set", "{\"name\":\"gain\",\"value\":\"1\"}"));
        assertEquals(400, ambiguous.status());
        assertTrue(ambiguous.body().contains("ambiguous"), ambiguous.body());
        assertTrue(ambiguous.body().contains("Shooter"), ambiguous.body());
        assertTrue(ambiguous.body().contains("Drive"), ambiguous.body());
        // Neither entry was written.
        assertEquals(0, a[0], 1e-9);
        assertEquals(0, b[0], 1e-9);

        Response grouped = registry.handleApi(post("/set",
                "{\"group\":\"Drive\",\"name\":\"gain\",\"value\":\"2\"}"));
        assertEquals(200, grouped.status(), grouped.body());
        assertEquals(0, a[0], 1e-9);
        assertEquals(2, b[0], 1e-9);
    }

    @Test
    void brokenGetterIsIsolatedPerEntry() {
        double[] ok = {42};
        ConfigRegistry registry = new ConfigRegistry()
                .registerDouble("G", "ok", () -> ok[0], v -> ok[0] = v)
                .registerDouble("G", "broken",
                        () -> { throw new IllegalStateException("sensor gone"); },
                        v -> { });

        String json = registry.toJson();
        assertTrue(json.contains("\"name\":\"ok\""), json);
        assertTrue(json.contains("\"value\":42"), json);
        assertTrue(json.contains("\"name\":\"broken\""), json);
        assertTrue(json.contains("\"value\":null"), json);
        assertTrue(json.contains("sensor gone"), json);
    }

    // ------------------------------------------------------------------
    // Scanning: shadowing + per-field isolation
    // ------------------------------------------------------------------

    static class ShadowBase {
        @DashboardConfig(group = "Base")
        double gain = 1;
        @DashboardConfig(group = "Base")
        double onlyBase = 2;
    }

    static class ShadowSub extends ShadowBase {
        @DashboardConfig(group = "Sub")
        double gain = 10; // shadows ShadowBase.gain
    }

    static class BadBounds {
        @DashboardConfig(group = "G", min = 10, max = 5)
        double bad = 0;
        @DashboardConfig(group = "G")
        double good = 3;
    }

    @Test
    void scanShadowedFieldDedupesToSubclass() {
        ShadowSub instance = new ShadowSub();
        ConfigRegistry registry = new ConfigRegistry().scanInstance(instance);
        assertEquals(2, registry.size());
        assertNull(registry.find("Base", "gain"));
        assertEquals(10.0, registry.find("Sub", "gain").get());
        assertTrue(registry.setValue("Sub", "gain", "7"));
        assertEquals(7, instance.gain, 1e-9);
        assertEquals(1, ((ShadowBase) instance).gain, 1e-9);
    }

    @Test
    void scanBadFieldDoesNotAbortRest() {
        BadBounds instance = new BadBounds();
        ConfigRegistry registry = new ConfigRegistry().scanInstance(instance);
        assertNull(registry.find("G", "bad"));
        assertEquals(3.0, registry.find("G", "good").get());
    }

    // ------------------------------------------------------------------
    // GraphRegistry
    // ------------------------------------------------------------------

    @Test
    void graphRejectsNonFiniteTimestampsAndSortsOutOfOrder() {
        GraphRegistry graphs = new GraphRegistry();
        graphs.add("rpm", 1, Double.NaN);
        graphs.add("rpm", 2, Double.POSITIVE_INFINITY);
        graphs.add("rpm", 3, Double.NEGATIVE_INFINITY);
        assertTrue(graphs.points("rpm").isEmpty());
        assertTrue(graphs.seriesNames().isEmpty());

        graphs.add("rpm", 30, 300);
        graphs.add("rpm", 10, 100);
        graphs.add("rpm", 20, 200);
        graphs.add("rpm", 25, 200); // same timestamp: after existing
        List<double[]> points = graphs.points("rpm");
        assertEquals(4, points.size());
        assertEquals(100, points.get(0)[0], 1e-9);
        assertEquals(200, points.get(1)[0], 1e-9);
        assertEquals(20, points.get(1)[1], 1e-9);
        assertEquals(25, points.get(2)[1], 1e-9);
        assertEquals(300, points.get(3)[0], 1e-9);
    }

    @Test
    void graphCapsDistinctSeries() {
        GraphRegistry graphs = new GraphRegistry(10, 2);
        graphs.add("a", 1, 1);
        graphs.add("b", 1, 1);
        graphs.add("c", 1, 1); // past the cap: ignored
        assertEquals(2, graphs.seriesCount());
        assertTrue(graphs.points("c").isEmpty());
        // Existing series keep accepting points.
        graphs.add("a", 2, 2);
        assertEquals(2, graphs.points("a").size());
        // Clearing frees a slot.
        graphs.clear("b");
        graphs.add("c", 1, 1);
        assertEquals(1, graphs.points("c").size());
        assertThrows(IllegalArgumentException.class,
                () -> new GraphRegistry(10, 0));
    }

    // ------------------------------------------------------------------
    // Page detach lifecycle
    // ------------------------------------------------------------------

    static class RecordingPage extends Page {
        private final String id;
        final AtomicInteger detaches = new AtomicInteger();
        boolean throwOnDetach;

        RecordingPage(String id) {
            this.id = id;
        }

        @Override public String id() { return id; }
        @Override public String title() { return id; }

        @Override
        public void onDetach() {
            detaches.incrementAndGet();
            if (throwOnDetach) throw new IllegalStateException("boom");
        }
    }

    @Test
    void replaceAndRemoveCallOnDetach() {
        UtilDashboard dashboard = new UtilDashboard();
        RecordingPage first = new RecordingPage("custom");
        RecordingPage second = new RecordingPage("custom");
        dashboard.addPage(first);
        assertEquals(0, first.detaches.get());
        dashboard.addPage(second); // replaces first
        assertEquals(1, first.detaches.get());
        assertEquals(0, second.detaches.get());
        // Re-adding the same instance is not a detach.
        dashboard.addPage(second);
        assertEquals(0, second.detaches.get());
        assertTrue(dashboard.removePage("custom"));
        assertEquals(1, second.detaches.get());
        assertFalse(dashboard.removePage("custom"));
        assertEquals(1, second.detaches.get());
    }

    @Test
    void brokenOnDetachDoesNotBreakPageManagement() {
        UtilDashboard dashboard = new UtilDashboard();
        RecordingPage bad = new RecordingPage("custom");
        bad.throwOnDetach = true;
        dashboard.addPage(bad);
        dashboard.addPage(new RecordingPage("custom")); // must not throw
        assertEquals(1, bad.detaches.get());
        assertTrue(dashboard.removePage("custom"));
    }

    @Test
    void replacingLogcatPageStopsItsReader() throws Exception {
        UtilDashboard dashboard = new UtilDashboard();
        LogcatPage logcat = new LogcatPage(1000, "/bin/sh", "-c",
                "i=0; while true; do"
                        + " echo \"12-17 21:00:00.100  1234  1300 I Tag: line $i\";"
                        + " i=$((i+1)); sleep 0.05; done");
        dashboard.addPage(logcat);
        long deadline = System.currentTimeMillis() + 10000;
        while (logcat.snapshot().isEmpty()
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(25);
        }
        assertFalse(logcat.snapshot().isEmpty(), "reader never streamed");
        dashboard.addPage(new RecordingPage("logcat"));
        int stoppedAt = logcat.snapshot().size();
        Thread.sleep(400);
        assertEquals(stoppedAt, logcat.snapshot().size(),
                "reader kept streaming after replace");
    }

    // ------------------------------------------------------------------
    // DashboardTelemetry ordering / wrap
    // ------------------------------------------------------------------

    /** Fake real telemetry with scriptable update/autoClear. */
    private static Telemetry fakeReal(List<String> calls,
                                      AtomicBoolean autoClear,
                                      AtomicBoolean updateResult,
                                      AtomicBoolean updateThrows) {
        return (Telemetry) Proxy.newProxyInstance(
                DomainFixesTest.class.getClassLoader(),
                new Class<?>[]{Telemetry.class},
                (proxy, method, args) -> {
                    calls.add(method.getName());
                    switch (method.getName()) {
                        case "isAutoClear":
                            return autoClear.get();
                        case "setAutoClear":
                            autoClear.set((Boolean) args[0]);
                            return null;
                        case "update":
                            if (updateThrows.get()) {
                                throw new IllegalStateException("ds gone");
                            }
                            return updateResult.get();
                        default:
                            if (method.getReturnType() == boolean.class) return true;
                            if (method.getReturnType() == int.class) return 0;
                            if (method.getReturnType() == String.class) return "";
                            return null;
                    }
                });
    }

    @Test
    void updateForwardsFirstAndSnapshotsOnlyOnSuccess() {
        List<String> calls = new ArrayList<>();
        AtomicBoolean autoClear = new AtomicBoolean(true);
        AtomicBoolean updateResult = new AtomicBoolean(true);
        AtomicBoolean updateThrows = new AtomicBoolean(false);
        DashboardTelemetry capture = new DashboardTelemetry();
        Telemetry telemetry = capture.wrap(
                fakeReal(calls, autoClear, updateResult, updateThrows));

        telemetry.addData("rpm", 100);
        assertTrue(telemetry.update());
        assertEquals("100", capture.lines().get("rpm"));
        long seq = capture.updateSeq();

        // Real update declines: no new snapshot, pending kept.
        updateResult.set(false);
        telemetry.addData("rpm", 200);
        assertFalse(telemetry.update());
        assertEquals("100", capture.lines().get("rpm"));
        assertEquals(seq, capture.updateSeq());

        // Real update throws: propagates, still no snapshot.
        updateResult.set(true);
        updateThrows.set(true);
        assertThrows(IllegalStateException.class, telemetry::update);
        assertEquals("100", capture.lines().get("rpm"));
        assertEquals(seq, capture.updateSeq());

        // Recovery publishes the pending frame.
        updateThrows.set(false);
        assertTrue(telemetry.update());
        assertEquals("200", capture.lines().get("rpm"));
    }

    @Test
    void wrapSyncsAutoClearAndDetectsRewrap() {
        List<String> calls = new ArrayList<>();
        AtomicBoolean autoClear = new AtomicBoolean(false);
        DashboardTelemetry capture = new DashboardTelemetry();
        assertTrue(capture.isAutoClear()); // default
        Telemetry wrapped = capture.wrap(fakeReal(calls, autoClear,
                new AtomicBoolean(true), new AtomicBoolean(false)));
        // Synced from the real telemetry at wrap time.
        assertFalse(capture.isAutoClear());

        // Re-wrapping with the same capture is a no-op.
        assertSame(wrapped, capture.wrap(wrapped));

        // With auto-clear off, frames accumulate instead of clearing.
        wrapped.addData("a", 1);
        assertTrue(wrapped.update());
        wrapped.addData("b", 2);
        assertTrue(wrapped.update());
        assertEquals("1", capture.lines().get("a"));
        assertEquals("2", capture.lines().get("b"));

        // Another capture wrapping ours unwraps to the real telemetry:
        // only the new capture sees subsequent frames.
        DashboardTelemetry other = new DashboardTelemetry();
        Telemetry rewrapped = other.wrap(wrapped);
        rewrapped.addData("c", 3);
        assertTrue(rewrapped.update());
        assertEquals("3", other.lines().get("c"));
        assertFalse(capture.lines().containsKey("c"));
    }

    @Test
    void toJsonIsOneConsistentPacket() {
        DashboardTelemetry capture = new DashboardTelemetry();
        capture.addData("rpm", 3200);
        capture.addLine("ready");
        capture.update();
        String json = capture.toJson();
        assertTrue(json.contains("\"rpm\":3200"), json);
        assertTrue(json.contains("\"lines\":[\"ready\"]"), json);
        assertTrue(json.contains("\"seq\":1"), json);
    }
}
