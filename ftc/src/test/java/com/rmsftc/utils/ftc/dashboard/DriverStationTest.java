package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.ftc.dashboard.pages.DriverStationPage;
import com.rmsftc.utils.ftc.dashboard.pages.LogcatPage;
import com.rmsftc.utils.ftc.dashboard.pages.OpModePage;
import com.rmsftc.utils.logger.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The DriverStation page: one default page holding the OpModes,
 * Telemetry, Graph, Config, and Logcat panels, with panel APIs
 * nested under {@code /api/page/driverstation/<panel>/...} and
 * WebSocket messages addressed by panel.
 */
class DriverStationTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    private static Request request(String method, String subPath) {
        return request(method, subPath, "");
    }

    private static Request request(String method, String subPath, String body) {
        return new Request(method, subPath,
                "/api/page/driverstation" + subPath, subPath,
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(), body);
    }

    /** Recording OpMode control + real registries behind the context. */
    private static final class FakeContext implements DashboardContext {
        final List<String> opModeCalls = new ArrayList<>();
        final List<String> broadcasts = new ArrayList<>();
        final DashboardTelemetry telemetry = new DashboardTelemetry();
        final ConfigRegistry config = new ConfigRegistry();
        final GraphRegistry graphs = new GraphRegistry();

        private final OpModeControl opModes = new OpModeControl() {
            @Override
            public List<String> opModeNames() {
                return Arrays.asList("RedAuto", "BlueTeleOp");
            }

            @Override
            public String activeName() {
                return opModeCalls.isEmpty() ? null : "RedAuto";
            }

            @Override
            public String state() {
                return "init";
            }

            @Override
            public boolean init(String name) {
                opModeCalls.add("init:" + name);
                return true;
            }

            @Override
            public boolean start() {
                opModeCalls.add("start");
                return true;
            }

            @Override
            public boolean stop() {
                opModeCalls.add("stop");
                return true;
            }
        };

        @Override
        public OpModeControl opModes() {
            return opModes;
        }

        @Override
        public DashboardTelemetry telemetry() {
            return telemetry;
        }

        @Override
        public PageControl pages() {
            return null;
        }

        @Override
        public ConfigRegistry config() {
            return config;
        }

        @Override
        public GraphRegistry graphs() {
            return graphs;
        }

        @Override
        public void broadcast(String type, String jsonPayload) {
            broadcasts.add(type + ":" + jsonPayload);
        }

        @Override
        public void navigate(String pageId) {
        }
    }

    @Test
    void defaultPagesAreHomeDriverStationAndLogFiles() {
        UtilDashboard dashboard = new UtilDashboard();
        dashboard.addDefaultPages(new File("logs"));
        try {
            List<String> ids = new ArrayList<>();
            List<String> titles = new ArrayList<>();
            for (Page page : dashboard.pageList()) {
                ids.add(page.id());
                titles.add(page.title());
            }
            assertEquals(Arrays.asList("home", "driverstation", "logger"), ids);
            assertEquals(Arrays.asList("Home", "DriverStation", "Log Files"),
                    titles);
            assertEquals("home", dashboard.homePageId());
        } finally {
            dashboard.removePage("driverstation");
        }
    }

    @Test
    void panelsAreTheFiveBuiltInsInDisplayOrder() {
        DriverStationPage page = new DriverStationPage();
        try {
            assertEquals("driverstation", page.id());
            assertEquals("DriverStation", page.title());
            assertEquals("", page.html());
            List<String> ids = new ArrayList<>();
            for (Page panel : page.panels()) {
                ids.add(panel.id());
                assertFalse(panel.title().isEmpty(), panel.id());
            }
            assertEquals(DriverStationPage.PANEL_IDS, ids);
            assertEquals(Arrays.asList("opmodes", "telemetry", "graph",
                    "config", "logcat"), ids);
            assertNotNull(page.panel("config"));
            assertNull(page.panel("logger"));
            assertTrue(page.hasPanel("logcat"));
            assertFalse(page.hasPanel("home"));

            String json = page.dataJson();
            assertTrue(json.contains("\"id\":\"driverstation\""), json);
            assertTrue(json.contains("\"id\":\"opmodes\""), json);
            assertTrue(json.contains("\"title\":\"Logcat\""), json);
        } finally {
            page.onDetach();
        }
    }

    @Test
    void panelApisRouteUnderDriverStation() {
        FakeContext context = new FakeContext();
        DriverStationPage page = new DriverStationPage();
        page.attach(context);
        try {
            // Root/data lists the panels.
            Response root = page.onApi(request("GET", "/data"));
            assertEquals(200, root.status());
            assertTrue(root.body().contains("\"panels\""), root.body());
            assertEquals(404, page.onApi(request("POST", "/data")).status());
            assertEquals(404, page.onApi(request("GET", "/bogus/data")).status());

            // OpModes panel.
            Response opData = page.onApi(request("GET", "/opmodes/data"));
            assertTrue(opData.body().contains("RedAuto"), opData.body());
            assertEquals(200, page.onApi(request("POST", "/opmodes/init",
                    "{\"name\":\"RedAuto\"}")).status());
            assertEquals(200, page.onApi(
                    request("POST", "/opmodes/start")).status());
            assertEquals(200, page.onApi(
                    request("POST", "/opmodes/stop")).status());
            assertEquals(Arrays.asList("init:RedAuto", "start", "stop"),
                    context.opModeCalls);

            // Telemetry panel.
            context.telemetry.addData("Battery", 12.5);
            Response tel = page.onApi(request("GET", "/telemetry/data"));
            assertTrue(tel.body().contains("Battery"), tel.body());

            // Config panel, including a set through the nested route.
            final double[] rpm = {1000};
            context.config.registerDouble("Shooter", "targetRpm",
                    () -> rpm[0], value -> rpm[0] = value, 0, 6000);
            Response set = page.onApi(request("POST", "/config/set",
                    "{\"group\":\"Shooter\",\"name\":\"targetRpm\","
                            + "\"value\":\"3200\"}"));
            assertEquals(200, set.status(), set.body());
            assertEquals(3200.0, rpm[0], 1e-9);
            assertTrue(page.onApi(request("GET", "/config/data")).body()
                    .contains("targetRpm"));

            // Graph panel.
            context.graphs.add("batteryVolts", 12.5);
            assertTrue(page.onApi(request("GET", "/graph/data")).body()
                    .contains("batteryVolts"));
            Response cleared = page.onApi(request("POST", "/graph/clear"));
            assertFalse(cleared.body().contains("batteryVolts"),
                    cleared.body());

            // Logcat panel.
            Logger.info("Shooter", "spun up");
            Response log = page.onApi(request("GET", "/logcat/data"));
            assertTrue(log.body().contains("spun up"), log.body());
            assertEquals(200, page.onApi(
                    request("POST", "/logcat/clear")).status());
            assertFalse(page.onApi(request("GET", "/logcat/data")).body()
                    .contains("spun up"));
        } finally {
            page.detach();
        }
    }

    @Test
    void attachPropagatesToPanelsAndDetachReleasesLogcatSink() {
        FakeContext context = new FakeContext();
        DriverStationPage page = new DriverStationPage();
        LogcatPage logcat = (LogcatPage) page.panel("logcat");
        page.attach(context);
        for (Page panel : page.panels()) {
            assertTrue(panel.hasContext(), panel.id());
        }
        Logger.info("Shooter", "live line");
        assertEquals(1, logcat.snapshot().size());
        assertTrue(context.broadcasts.toString().contains("logcat:"),
                context.broadcasts.toString());

        page.detach();
        for (Page panel : page.panels()) {
            assertFalse(panel.hasContext(), panel.id());
        }
        Logger.info("Shooter", "after detach");
        assertEquals(1, logcat.snapshot().size());
    }

    @Test
    void webSocketMessagesAddressPanels() {
        FakeContext context = new FakeContext();
        DriverStationPage page = new DriverStationPage();
        page.attach(context);
        try {
            // Explicit panel field.
            page.onMessage("{\"page\":\"driverstation\","
                    + "\"panel\":\"opmodes\",\"action\":\"init\","
                    + "\"name\":\"RedAuto\"}");
            // Old standalone addressing.
            page.onMessage("{\"page\":\"opmodes\",\"action\":\"start\"}");
            // No panel: init/start/stop infer the OpModes panel.
            page.onMessage("{\"page\":\"driverstation\","
                    + "\"action\":\"stop\"}");
            assertEquals(Arrays.asList("init:RedAuto", "start", "stop"),
                    context.opModeCalls);

            // A panel-scoped clear only clears that panel; a bare
            // clear is offered to every panel (old broadcast behavior).
            Logger.info("Shooter", "line");
            context.graphs.add("batteryVolts", 12.5);
            page.onMessage("{\"page\":\"driverstation\","
                    + "\"panel\":\"logcat\"}");
            page.onMessage("clear");
            LogcatPage logcat = (LogcatPage) page.panel("logcat");
            assertTrue(logcat.snapshot().isEmpty());
            assertFalse(context.graphs.toJson().contains("batteryVolts"),
                    context.graphs.toJson());
        } finally {
            page.detach();
        }
    }

    @Test
    void dashboardRoutesPanelWebSocketMessagesAndStandalonePanels() {
        final List<String> received = new ArrayList<>();
        Page recordingPanel = new Page() {
            @Override
            public String id() {
                return "opmodes";
            }

            @Override
            public String title() {
                return "Recording";
            }

            @Override
            public void onMessage(String json) {
                received.add(json);
            }
        };
        UtilDashboard dashboard = new UtilDashboard();
        dashboard.addPage(new DriverStationPage(recordingPanel));
        try {
            // {"page":"opmodes"} with no standalone page of that id
            // reaches the DriverStation panel.
            dashboard.onWsMessage("{\"page\":\"opmodes\","
                    + "\"action\":\"start\"}");
            assertEquals(1, received.size());

            // A panel class added directly is a standalone page next
            // to the DriverStation, with its own API route.
            dashboard.addPage(new OpModePage());
            List<String> ids = new ArrayList<>();
            for (Page page : dashboard.pageList()) {
                ids.add(page.id());
            }
            assertTrue(ids.contains("driverstation"), ids.toString());
            assertTrue(ids.contains("opmodes"), ids.toString());
            Response data = dashboard.handle(new Request("GET",
                    "/api/page/opmodes/data",
                    Collections.<String, String>emptyMap(),
                    Collections.<String, String>emptyMap(), ""));
            assertNotNull(data);
            assertEquals(200, data.status());
        } finally {
            dashboard.removePage("driverstation");
            dashboard.removePage("opmodes");
        }
    }

    @Test
    void webUiRendersPanelsOnDriverStationPage() {
        String js = DashboardAssets.js();
        // One DriverStation page with panel sections, panel APIs
        // nested under it, and no standalone panel page routes.
        assertTrue(js.contains("renderDriverStation"), js.length() + "");
        assertTrue(js.contains("'/api/page/driverstation/' + panel"));
        assertTrue(js.contains("panel-opmodes-body"));
        assertFalse(js.contains("/api/page/opmodes/"));
        assertFalse(js.contains("/api/page/telemetry/"));
        assertFalse(js.contains("/api/page/logcat/"));
        assertFalse(js.contains("/api/page/config/"));
        assertFalse(js.contains("/api/page/graph/"));
        // Audit fixes ride along in the same assets.
        assertTrue(js.contains("var groups = Object.create(null)"));
        assertFalse(js.contains("var groups = {}"));
        assertTrue(js.contains("AbortController"));
        assertTrue(js.contains("action !== 'stop'"));
        assertTrue(DashboardAssets.css().contains(".ds-panel"));
    }

    @Test
    void webUiHasOpModeDropdownsAndLogViewer() {
        String js = DashboardAssets.js();
        // OpModes bucket by flavor into Auto/TeleOp/Utility dropdowns.
        assertTrue(js.contains("opBucket"), "bucketing present");
        assertTrue(js.contains("'Auto'") && js.contains("'TeleOp'")
                && js.contains("'Utility'"), "three dropdowns");
        assertTrue(js.contains("data-op-group"), "collapsible headers");
        assertTrue(js.contains("aria-expanded"), "dropdown a11y state");
        assertTrue(DashboardAssets.css().contains(".op-group-head"));
        // Search still spans groups; init/start wiring unchanged.
        assertTrue(js.contains("data-init") && js.contains("data-start"));
        // Log viewer: view route, follow, level/type filters, earlier.
        assertTrue(js.contains("/api/page/logger/view?"), "view endpoint");
        assertTrue(js.contains("openLogViewer"), "viewer opens in page");
        assertTrue(js.contains("Follow tail"), "live follow control");
        assertTrue(js.contains("log-viewer-level"), "level filter");
        assertTrue(js.contains("log-viewer-type"), "type filter");
        assertTrue(js.contains("Load earlier lines"), "load earlier");
        assertTrue(js.contains("data-view"), "view buttons on file rows");
    }
}
