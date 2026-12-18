package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.ftc.dashboard.pages.OpModePage;

import org.firstinspires.ftc.robotcore.external.Telemetry;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fixes from the comparison pass vs FTC Dashboard / Pulse / Panels. */
class ComparisonFixesTest {

    @Test
    void retainedTelemetrySurvivesUpdateAndClear() {
        DashboardTelemetry capture = new DashboardTelemetry();
        Telemetry telemetry = capture.asTelemetry();
        telemetry.addData("sticky", 1).setRetained(true);
        telemetry.addData("frame", 2);
        telemetry.update();
        telemetry.addData("frame", 3);
        telemetry.update();
        assertEquals("1", capture.lines().get("sticky"));
        assertEquals("3", capture.lines().get("frame"));

        telemetry.clear();
        telemetry.update();
        assertEquals("1", capture.lines().get("sticky"));
        assertFalse(capture.lines().containsKey("frame"));

        telemetry.clearAll();
        telemetry.update();
        assertTrue(capture.lines().isEmpty());
    }

    @Test
    void itemAndLineHandlesCaptureChaining() {
        DashboardTelemetry capture = new DashboardTelemetry();
        Telemetry telemetry = capture.asTelemetry();
        Telemetry.Item item = telemetry.addData("rpm", 100);
        item.setValue(200);
        item.addData("amps", 4.5);
        telemetry.addLine("hdr").addData("mode", "AUTO");
        telemetry.update();
        assertEquals("200", capture.lines().get("rpm"));
        assertEquals("4.5", capture.lines().get("amps"));
        assertEquals("AUTO", capture.lines().get("mode"));
        assertEquals("hdr", capture.plainLines().get(0));

        telemetry.addData("rpm", 300);
        assertTrue(telemetry.removeItem(item));
        telemetry.update();
        assertFalse(capture.lines().containsKey("rpm"));
    }

    @Test
    void numericTelemetryStaysNumericWithSeqAndTime() {
        DashboardTelemetry capture = new DashboardTelemetry();
        capture.addData("rpm", 3200);
        capture.addData("mode", "AUTO");
        capture.addData("formatted", "%.1f", 1.25);
        capture.update();
        String json = capture.toJson();
        assertTrue(json.contains("\"rpm\":3200"), json);
        assertTrue(json.contains("\"mode\":\"AUTO\""), json);
        assertTrue(json.contains("\"seq\":1"), json);
        assertTrue(capture.updateTimeMs() > 0);
        assertEquals(3200.0, capture.numericValues().get("rpm"), 1e-9);
        assertFalse(capture.numericValues().containsKey("formatted"));
    }

    @Test
    void captureOnlyActionsRunOnUpdate() {
        DashboardTelemetry capture = new DashboardTelemetry();
        Telemetry telemetry = capture.asTelemetry();
        AtomicInteger runs = new AtomicInteger();
        Object token = telemetry.addAction(
                () -> telemetry.addData("fromAction", runs.incrementAndGet()));
        telemetry.update();
        assertEquals(1, runs.get());
        assertEquals("1", capture.lines().get("fromAction"));
        assertTrue(telemetry.removeAction(token));
        telemetry.update();
        assertEquals(1, runs.get());
        assertFalse(capture.lines().containsKey("fromAction"));
    }

    @Test
    void renamedTelemetryKeepsTextAndNumericViewsConsistent() {
        DashboardTelemetry capture = new DashboardTelemetry();
        Telemetry telemetry = capture.asTelemetry();
        Telemetry.Item item = telemetry.addData("source", "text");
        telemetry.addData("target", 10);
        item.setCaption("target");
        telemetry.update();
        assertEquals(Collections.singletonMap("target", "text"), capture.lines());
        assertTrue(capture.numericValues().isEmpty());
    }

    @Test
    void graphSamplesOnlyFreshPublishedTelemetry() {
        UtilDashboard dashboard = new UtilDashboard();
        DashboardTelemetry capture = dashboard.telemetry();
        capture.clearAll();
        try {
            capture.addData("rpm", 5);
            dashboard.sampleTelemetryGraph();
            assertTrue(dashboard.graphs().points("rpm").isEmpty());

            capture.update();
            long publishTime = capture.updateTimeMs();
            dashboard.sampleTelemetryGraph();
            dashboard.sampleTelemetryGraph();
            assertEquals(1, dashboard.graphs().points("rpm").size());
            assertArrayEquals(new double[]{publishTime, 5},
                    dashboard.graphs().points("rpm").get(0));

            dashboard.graphs().clear();
            dashboard.sampleTelemetryGraph();
            assertTrue(dashboard.graphs().points("rpm").isEmpty());
            capture.addData("rpm", 6).update();
            dashboard.sampleTelemetryGraph();
            assertArrayEquals(new double[]{capture.updateTimeMs(), 6},
                    dashboard.graphs().points("rpm").get(0));
        } finally {
            capture.clearAll();
        }
    }

    public static class Pid {
        public double kP = 0.1;
        public double kI = 0.0;
    }

    public static class Tuning {
        @DashboardConfig(group = "Shooter")
        public static double[] table = {100, 200, 300};
        @DashboardConfig(group = "Shooter")
        public static String[] labels = {"a", "b"};
        @DashboardConfig
        public static Pid pid = new Pid();
    }

    @Test
    void configArraysAndNestedObjects() {
        Tuning.table = new double[]{100, 200, 300};
        Tuning.pid = new Pid();
        ConfigRegistry registry = new ConfigRegistry().scan(Tuning.class);

        ConfigRegistry.Entry table = registry.find("Shooter", "table");
        assertEquals("double[]", table.toJson().contains("\"type\":\"double[]\"")
                ? "double[]" : table.toJson());
        assertTrue(table.toJson().contains("[100,200,300]"), table.toJson());
        table.setFromString("[400, 500]");
        assertArrayEquals(new double[]{400, 500}, Tuning.table, 1e-9);

        ConfigRegistry.Entry labels = registry.find("Shooter", "labels");
        labels.setFromString("[\"x,y\", \"z\"]");
        assertArrayEquals(new String[]{"x,y", "z"}, Tuning.labels);

        // Nested holder flattens into a group named after the field.
        ConfigRegistry.Entry kP = registry.find("pid", "kP");
        assertTrue(kP != null, registry.toJson());
        kP.setFromString("0.25");
        assertEquals(0.25, Tuning.pid.kP, 1e-9);
    }

    @Test
    void nestedConfigUsesCurrentHolderAndRecoversAfterNull() {
        Pid previous = Tuning.pid;
        try {
            Tuning.pid = null;
            ConfigRegistry registry = new ConfigRegistry().scan(Tuning.class);
            ConfigRegistry.Entry kP = registry.find("pid", "kP");
            assertTrue(kP.toJson().contains("\"error\":\"config holder is null: pid\""));
            Request write = new Request("POST", "/set", null, null,
                    "{\"group\":\"pid\",\"name\":\"kP\",\"value\":\"0.3\"}");
            assertEquals(500, registry.handleApi(write).status());

            Tuning.pid = new Pid();
            Pid oldHolder = Tuning.pid;
            assertEquals(0.1, (double) kP.get());
            Tuning.pid = new Pid();
            assertEquals(200, registry.handleApi(write).status());
            assertEquals(0.3, Tuning.pid.kP);
            assertEquals(0.1, oldHolder.kP);
        } finally {
            Tuning.pid = previous;
        }
    }

    @Test
    void opModeInfoJsonCarriesGroupAndType() {
        OpModeControl control = new OpModeControl() {
            @Override public List<String> opModeNames() {
                return Collections.singletonList("RedAuto");
            }
            @Override public List<OpModeInfo> opModeInfos() {
                return Collections.singletonList(
                        new OpModeInfo("RedAuto", "Comp", "autonomous", "scores"));
            }
            @Override public String activeName() { return null; }
            @Override public String state() { return "stopped"; }
            @Override public boolean init(String name) { return false; }
            @Override public boolean start() { return false; }
            @Override public boolean stop() { return false; }
        };
        String json = control.toJson();
        assertTrue(json.contains("\"name\":\"RedAuto\""), json);
        assertTrue(json.contains("\"group\":\"Comp\""), json);
        assertTrue(json.contains("\"type\":\"autonomous\""), json);
    }

    @Test
    void opModePageReportsRefusedActions() {
        assertEquals("{\"ok\":false,\"state\":\"stopped\"}",
                OpModePage.withOk("{\"state\":\"stopped\"}", false));
        assertEquals("{\"ok\":true}",
                OpModePage.withOk("{}", true));
    }

    @Test
    void batteryVoltageIsSmoothedAndInHomeJson() {
        UtilDashboard dashboard = new UtilDashboard();
        assertTrue(Double.isNaN(dashboard.batteryVoltage()));
        double[] readings = {12.0, 13.0};
        AtomicInteger index = new AtomicInteger();
        dashboard.batteryVoltage(
                () -> readings[Math.min(index.getAndIncrement(), 1)]);
        assertEquals(12.0, dashboard.batteryVoltage(), 1e-9);
        double smoothed = dashboard.batteryVoltage(); // 12 + 0.2*(13-12)
        assertEquals(12.2, smoothed, 1e-9);
        assertTrue(dashboard.homeJson().contains("\"batteryVoltage\":12."),
                dashboard.homeJson());
        dashboard.batteryVoltage(() -> 10.0);
        assertEquals(10.0, dashboard.batteryVoltage());
        dashboard.batteryVoltage(null);
        assertTrue(dashboard.homeJson().contains("\"batteryVoltage\":null"));
    }

    @Test
    void graphClearIsReflectedInSnapshot() {
        GraphRegistry graphs = new GraphRegistry();
        graphs.add("rpm", 1, 1000);
        graphs.clear();
        // The JS now rebuilds from this snapshot, so empty means empty.
        assertEquals("{\"series\":{}}", graphs.toJson());
        assertTrue(Arrays.asList("rpm").size() == 1);
    }
}
