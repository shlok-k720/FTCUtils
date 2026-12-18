package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.ftc.dashboard.logger.LoggerPage;
import com.rmsftc.utils.ftc.dashboard.pages.ConfigPage;
import com.rmsftc.utils.ftc.dashboard.pages.DriverStationPage;
import com.rmsftc.utils.ftc.dashboard.pages.GraphPage;
import com.rmsftc.utils.ftc.dashboard.pages.HomePage;
import com.rmsftc.utils.ftc.dashboard.pages.LogcatPage;
import com.rmsftc.utils.ftc.dashboard.pages.OpModePage;
import com.rmsftc.utils.ftc.dashboard.pages.TelemetryPage;
import com.rmsftc.utils.logger.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The default pages: ids/titles, the built-in {@code html()}
 * convention, request parsing, and delegation to the context
 * services through a fake {@link DashboardContext} (real
 * telemetry/config/graph registries, recording OpMode control).
 */
class PagesTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    private static Request request(String method, String path) {
        return new Request(method, path,
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(), "");
    }

    private static Request request(String method, String path, String body) {
        return new Request(method, path,
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(), body);
    }

    private static List<Page> defaultPages() {
        return Arrays.<Page>asList(
                new HomePage(),
                new DriverStationPage(),
                new LoggerPage(new File("logs")));
    }

    /** The DriverStation panels, still usable as standalone pages. */
    private static List<Page> panelPages() {
        return Arrays.<Page>asList(
                new OpModePage(),
                new TelemetryPage(),
                new GraphPage(),
                new ConfigPage(),
                new LogcatPage());
    }

    /** Recording OpMode control + real registries behind the context. */
    private static final class FakeContext implements DashboardContext {
        final List<String> opModeCalls = new ArrayList<>();
        final List<String> broadcasts = new ArrayList<>();
        final DashboardTelemetry telemetry = new DashboardTelemetry();
        final ConfigRegistry config = new ConfigRegistry();
        final GraphRegistry graphs = new GraphRegistry();
        List<Page> pageList = new ArrayList<>();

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

        private final PageControl pageControl = new PageControl() {
            @Override
            public List<Page> pages() {
                return pageList;
            }

            @Override
            public Page page(String id) {
                for (Page page : pageList) {
                    if (page.id().equals(id)) {
                        return page;
                    }
                }
                return null;
            }

            @Override
            public void navigate(String pageId) {
            }

            @Override
            public void redirect(String url) {
            }

            @Override
            public String homePageId() {
                return "home";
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
            return pageControl;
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
    void idsAndTitlesAreStableAndUnique() {
        List<String> expected = Arrays.asList(
                "home", "driverstation", "logger");
        Set<String> seen = new HashSet<>();
        List<Page> pages = defaultPages();
        assertEquals(expected.size(), pages.size());
        for (int i = 0; i < pages.size(); i++) {
            Page page = pages.get(i);
            assertEquals(expected.get(i), page.id());
            assertTrue(seen.add(page.id()), "duplicate id " + page.id());
            assertFalse(page.title().isEmpty(), page.id());
            assertFalse(page.description().isEmpty(), page.id());
        }
    }

    @Test
    void builtInPagesLeaveHtmlToTheWebUi() {
        // Page's convention: built-in types are rendered by the SPA
        // from /api/page/<id>/data and leave html() empty.
        for (Page page : defaultPages()) {
            assertEquals("", page.html(), page.id());
        }
        for (Page page : panelPages()) {
            assertEquals("", page.html(), page.id());
            assertFalse(page.title().isEmpty(), page.id());
            assertFalse(page.description().isEmpty(), page.id());
            page.onDetach();
        }
    }

    @Test
    void homeDataListsPagesFromContext() {
        FakeContext context = new FakeContext();
        HomePage home = new HomePage("Chimera", "20373");
        context.pageList = Arrays.<Page>asList(home, new OpModePage());
        home.attach(context);

        String json = home.dataJson();
        assertTrue(json.contains("\"title\":\"Chimera\""), json);
        assertTrue(json.contains("\"subtitle\":\"20373\""), json);
        assertTrue(json.contains("\"id\":\"home\""), json);
        assertTrue(json.contains("\"id\":\"opmodes\""), json);

        Response data = home.onApi(request("GET", "/data"));
        assertEquals(200, data.status());
        assertEquals(json, data.body());
        assertEquals(404, home.onApi(request("GET", "/bogus")).status());
    }

    @Test
    void opModeNameParsing() {
        assertEquals("RedAuto", OpModePage.nameOfBody("{\"name\":\"RedAuto\"}"));
        assertEquals("BlueTeleOp",
                OpModePage.nameOfBody("{ \"opmode\" : \"BlueTeleOp\" }"));
        assertEquals("BareName", OpModePage.nameOfBody("  BareName  "));
        assertNull(OpModePage.nameOfBody(""));
        assertNull(OpModePage.nameOfBody(null));
        assertNull(OpModePage.nameOfBody("{\"other\":1}"));
    }

    @Test
    void opModeActionsDriveTheControl() {
        FakeContext context = new FakeContext();
        OpModePage page = new OpModePage();
        page.attach(context);

        Response data = page.onApi(request("GET", "/data"));
        assertEquals(200, data.status());
        assertTrue(data.body().contains("RedAuto"), data.body());

        assertEquals(200, page.onApi(
                request("POST", "/init", "{\"name\":\"RedAuto\"}")).status());
        Map<String, String> query = new HashMap<>();
        query.put("name", "BlueTeleOp");
        assertEquals(200, page.onApi(new Request("POST", "/init", query,
                Collections.<String, String>emptyMap(), "")).status());
        assertEquals(200, page.onApi(request("POST", "/start")).status());
        assertEquals(200, page.onApi(request("POST", "/stop")).status());
        // GET on an action and unknown actions are 404, not actions.
        assertEquals(404, page.onApi(request("GET", "/start")).status());
        assertEquals(404, page.onApi(request("POST", "/bogus")).status());

        page.onMessage("{\"action\":\"init\",\"name\":\"RedAuto\"}");
        page.onMessage("start");

        assertEquals(Arrays.asList(
                "init:RedAuto", "init:BlueTeleOp", "start", "stop",
                "init:RedAuto", "start"), context.opModeCalls);
        assertFalse(context.broadcasts.isEmpty());
        assertTrue(context.broadcasts.get(0).startsWith("opmode:"),
                context.broadcasts.toString());
    }

    @Test
    void opModeActionsNeedContext() {
        OpModePage page = new OpModePage();
        assertFalse(page.perform("init", "RedAuto"));
        assertFalse(page.perform("start", null));
        assertFalse(page.perform("stop", null));
        assertFalse(page.perform("bogus", null));
        page.onMessage("start");
        Response data = page.onApi(request("GET", "/data"));
        assertTrue(data.body().contains("unavailable"), data.body());
    }

    @Test
    void telemetryConfigAndGraphDelegateToContext() {
        FakeContext context = new FakeContext();

        TelemetryPage telemetry = new TelemetryPage();
        telemetry.attach(context);
        context.telemetry.addData("Battery", 12.5);
        Response telData = telemetry.onApi(request("GET", "/data"));
        assertTrue(telData.body().contains("Battery"), telData.body());
        assertEquals(404, telemetry.onApi(request("GET", "/bogus")).status());

        ConfigPage config = new ConfigPage();
        config.attach(context);
        final double[] rpm = {1000};
        context.config.registerDouble("Shooter", "targetRpm",
                () -> rpm[0], value -> rpm[0] = value, 0, 6000);
        Response cfgData = config.onApi(request("GET", "/data"));
        assertTrue(cfgData.body().contains("targetRpm"), cfgData.body());
        Response set = config.onApi(request("POST", "/set",
                "{\"group\":\"Shooter\",\"name\":\"targetRpm\","
                        + "\"value\":\"3200\"}"));
        assertEquals(200, set.status(), set.body());
        assertEquals(3200.0, rpm[0], 1e-9);

        GraphPage graph = new GraphPage();
        graph.attach(context);
        context.graphs.add("batteryVolts", 12.5);
        Response graphData = graph.onApi(request("GET", "/data"));
        assertTrue(graphData.body().contains("batteryVolts"),
                graphData.body());
        Response cleared = graph.onApi(request("POST", "/clear"));
        assertEquals(200, cleared.status());
        assertFalse(cleared.body().contains("batteryVolts"),
                cleared.body());
        assertEquals(404, graph.onApi(request("GET", "/clear")).status());
    }

    @Test
    void contextBackedPagesDegradeWithoutContext() {
        for (Page page : Arrays.<Page>asList(
                new TelemetryPage(), new ConfigPage(), new GraphPage())) {
            Response data = page.onApi(request("GET", "/data"));
            assertTrue(data.body().contains("unavailable"),
                    page.id() + ": " + data.body());
        }
    }

    /** A stand-in logcat process printing threadtime lines. */
    private static LogcatPage fakeLogcat(int capacity, String script) {
        return new LogcatPage(capacity, "/bin/sh", "-c", script);
    }

    private static void awaitLines(LogcatPage page, int count)
            throws Exception {
        long deadline = System.currentTimeMillis() + 10000;
        while (page.snapshot().size() < count
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(25);
        }
        assertTrue(page.snapshot().size() >= count,
                "wanted " + count + " lines, got " + page.snapshot());
    }

    @Test
    void logcatStreamsProcessLinesAndClears() throws Exception {
        // All tags/processes, not just FTCUtils Logger: SDK, user
        // code, and System.out lines all arrive via logcat.
        LogcatPage page = fakeLogcat(10,
                "echo '12-17 21:00:00.100  1234  1300 I RobotCore: FTC starting';"
                + " echo '12-17 21:00:00.200  1234  1400 W Shooter: rpm droop';"
                + " echo '12-17 21:00:00.300  1234  1500 I System.out: hello';"
                + " exec sleep 30");
        try {
            awaitLines(page, 3);
            List<String> lines = page.snapshot();
            assertTrue(lines.get(0).contains("I RobotCore: FTC starting"),
                    lines.toString());
            assertTrue(lines.get(1).contains("W Shooter: rpm droop"),
                    lines.toString());
            assertTrue(lines.get(2).contains("I System.out: hello"),
                    lines.toString());
            assertTrue(page.isConnected());

            Response data = page.onApi(request("GET", "/data"));
            assertEquals(200, data.status());
            assertTrue(data.body().contains("RobotCore"), data.body());
            assertTrue(data.body().contains("\"source\":\"logcat\""),
                    data.body());

            Response cleared = page.onApi(request("POST", "/clear"));
            assertEquals(200, cleared.status());
            assertTrue(page.snapshot().isEmpty());
            page.onMessage("clear");
            assertTrue(page.snapshot().isEmpty());
        } finally {
            page.onDetach();
        }
    }

    @Test
    void logcatBufferIsCapped() throws Exception {
        LogcatPage page = fakeLogcat(3,
                "i=0; while [ $i -lt 5 ]; do"
                + " echo \"12-17 21:00:00.100  1234  1300 I Loop: iteration $i\";"
                + " i=$((i+1)); done; exec sleep 30");
        try {
            awaitLines(page, 3);
            Thread.sleep(200);
            List<String> lines = page.snapshot();
            assertEquals(3, lines.size(), lines.toString());
            assertTrue(lines.get(0).contains("iteration 2"), lines.toString());
            assertTrue(lines.get(2).contains("iteration 4"), lines.toString());
        } finally {
            page.onDetach();
        }
    }

}
