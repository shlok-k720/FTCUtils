package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.ftc.dashboard.pages.DriverStationPage;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Page groups: SequentialPageGroup stacking, PanelPageGroup
 * grid placement, DriverStation as a panel group, nested API
 * routing, WS addressing, and layout locking.
 */
class PageGroupTest {

    private static Request request(String method, String subPath) {
        return new Request(method, subPath,
                "/api/page/group" + subPath, subPath,
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(), "");
    }

    private static Page named(final String id) {
        return new Page() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public String title() {
                return id;
            }

            @Override
            public Response onApi(Request request) {
                return Response.json("{\"child\":\"" + id
                        + "\",\"sub\":\"" + request.subPath + "\"}");
            }
        };
    }

    @Test
    void sequentialGroupStacksChildrenInOrder() {
        SequentialPageGroup group = new SequentialPageGroup(
                "pit", "Pit", named("alpha"), named("beta"));
        assertEquals("sequential", group.layoutType());
        assertEquals(1, group.columns());
        assertEquals(2, group.children().size());
        assertEquals("alpha", group.children().get(0).id());
        assertNotNull(group.child("beta"));
        assertTrue(group.hasChild("alpha"));
        assertNull(group.child("gamma"));
        String json = group.layoutJson();
        assertTrue(json.contains("\"type\":\"sequential\""), json);
        assertTrue(json.contains("\"locked\":false"), json);
        assertTrue(json.indexOf("alpha") < json.indexOf("beta"), json);
        // Nested API routing reaches the child with its sub-path.
        Response data = group.onApi(request("GET", "/alpha/data"));
        assertTrue(data.body().contains("\"child\":\"alpha\""), data.body());
        assertTrue(data.body().contains("\"sub\":\"/data\""), data.body());
        assertEquals(404, group.onApi(request("GET", "/gamma/data")).status());
        // Root/data lists children (and the legacy panels mirror).
        Response root = group.onApi(request("GET", "/data"));
        assertTrue(root.body().contains("\"children\""), root.body());
        assertTrue(root.body().contains("\"panels\""), root.body());
    }

    @Test
    void panelGroupPlacesChildrenInGrid() {
        PanelPageGroup group = new PanelPageGroup("pit", "Pit")
                .columns(2)
                .place(named("opmodes"), 0, 0)
                .place(named("config"), 0, 1)
                .place(named("logcat"), 1, 0, 1, 2);
        assertEquals("panel", group.layoutType());
        assertEquals(2, group.columns());
        PanelPageGroup.Placement logcat = group.placementOf("logcat");
        assertEquals(1, logcat.row());
        assertEquals(0, logcat.column());
        assertEquals(2, logcat.columnSpan());
        String json = group.layoutJson();
        assertTrue(json.contains("\"type\":\"panel\""), json);
        assertTrue(json.contains("\"columns\":2"), json);
        assertTrue(json.contains("\"columnSpan\":2"), json);
        // Re-placing moves a child without duplicating it.
        group.place(group.child("config"), 2, 0);
        assertEquals(3, group.children().size());
        assertEquals(2, group.placementOf("config").row());
        // Unplaced children flow row-major.
        PanelPageGroup flow = new PanelPageGroup("flow", "Flow",
                named("a"), named("b"), named("c"));
        assertEquals(0, flow.placementOf("a").row());
        assertEquals(1, flow.placementOf("b").column());
        assertEquals(1, flow.placementOf("c").row());
        assertEquals(0, flow.placementOf("c").column());
        assertThrows(IllegalArgumentException.class,
                () -> group.place(named("x"), -1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> group.columns(0));
    }

    @Test
    void duplicateChildIdsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new SequentialPageGroup("g", "G",
                        named("a"), named("a")));
    }

    @Test
    void driverStationIsPanelGroupWithDefaultGrid() {
        DriverStationPage page = new DriverStationPage();
        try {
            assertTrue(page instanceof PanelPageGroup);
            assertEquals("panel", page.layoutType());
            assertEquals(2, page.columns());
            assertEquals(0, page.placementOf("opmodes").row());
            assertEquals(0, page.placementOf("opmodes").column());
            assertEquals(0, page.placementOf("config").row());
            assertEquals(1, page.placementOf("config").column());
            assertEquals(1, page.placementOf("graph").row());
            assertEquals(0, page.placementOf("graph").column());
            assertEquals(1, page.placementOf("telemetry").row());
            assertEquals(1, page.placementOf("telemetry").column());
            assertEquals(2, page.placementOf("logcat").row());
            assertEquals(2, page.placementOf("logcat").columnSpan());
            // Panel order/API compat unchanged.
            List<String> ids = new java.util.ArrayList<>();
            for (Page panel : page.panels()) {
                ids.add(panel.id());
            }
            assertEquals(DriverStationPage.PANEL_IDS, ids);
            String json = page.dataJson();
            assertTrue(json.contains("\"type\":\"panel\""), json);
            assertTrue(json.contains("\"panels\""), json);
        } finally {
            page.onDetach();
        }
    }

    @Test
    void lockingGroupAndDashboard() {
        PanelPageGroup group = new PanelPageGroup("pit", "Pit",
                named("a"));
        assertFalse(group.isLocked());
        group.locked(true);
        assertTrue(group.isLocked());
        assertTrue(group.layoutJson().contains("\"locked\":true"),
                group.layoutJson());

        UtilDashboard dashboard = new UtilDashboard();
        assertFalse(dashboard.isLocked());
        dashboard.locked(true);
        assertTrue(dashboard.isLocked());
        assertTrue(dashboard.homeJson().contains("\"locked\":true"),
                dashboard.homeJson());
        dashboard.locked(false);
        assertTrue(dashboard.homeJson().contains("\"locked\":false"),
                dashboard.homeJson());
    }

    @Test
    void groupChildrenAttachAndDetachWithGroup() {
        UtilDashboard dashboard = new UtilDashboard();
        SequentialPageGroup group = new SequentialPageGroup(
                "pit", "Pit", named("alpha"), named("beta"));
        dashboard.addPage(group);
        for (Page child : group.children()) {
            assertTrue(child.hasContext(), child.id());
        }
        dashboard.removePage("pit");
        for (Page child : group.children()) {
            assertFalse(child.hasContext(), child.id());
        }
    }

    @Test
    void webUiRendersGroupsWithDragAndGrid() {
        String js = DashboardAssets.js();
        assertTrue(js.contains("renderPageGroup"), "generic group renderer");
        assertTrue(js.contains("page-group-grid"), "panel grid");
        assertTrue(js.contains("page-group-stack"), "sequential stack");
        assertTrue(js.contains("wireGroupDrag"), "drag to rearrange");
        assertTrue(js.contains("utildash-layout-"), "layout persists");
        assertTrue(js.contains("groupLocked"), "locked honored");
        assertTrue(js.contains("Reset layout"), "reset to code layout");
        String css = DashboardAssets.css();
        assertTrue(css.contains(".page-group-grid"), css.length() + "");
        assertTrue(css.contains("grid-template-columns:repeat(var(--cols,2)"));
        assertTrue(css.contains(".drag-handle"));
    }

    @Test
    void tabSplitAccordionGridGroups() {
        TabPageGroup tabs = new TabPageGroup("tuning", "Tuning",
                named("telemetry"), named("graph"))
                .activeTab("graph");
        assertEquals("tab", tabs.layoutType());
        assertEquals("graph", tabs.activeTab());
        assertTrue(tabs.layoutJson().contains("\"activeTab\":\"graph\""),
                tabs.layoutJson());
        assertEquals(200, tabs.onApi(request("GET", "/graph/data")).status());

        SplitPageGroup split = new SplitPageGroup("watch", "Watch",
                named("telemetry"), named("graph")).ratio(0.4);
        assertEquals("split", split.layoutType());
        assertEquals(0.4, split.ratio(), 1e-9);
        assertTrue(split.layoutJson().contains("\"ratio\":0.4"),
                split.layoutJson());
        assertThrows(IllegalArgumentException.class,
                () -> split.ratio(0.05));
        assertThrows(IllegalArgumentException.class,
                () -> split.ratio(0.95));

        AccordionPageGroup accordion = new AccordionPageGroup(
                "pit2", "Pit", named("opmodes"), named("config"))
                .open("config").allowMultiple(false);
        assertEquals("accordion", accordion.layoutType());
        assertFalse(accordion.allowMultiple());
        assertTrue(accordion.openIds().contains("config"));
        assertTrue(accordion.layoutJson()
                .contains("\"allowMultiple\":false"),
                accordion.layoutJson());

        GridPageGroup grid = new GridPageGroup("status", "Status",
                named("a"), named("b"), named("c"), named("d"))
                .columns(2);
        assertEquals("grid", grid.layoutType());
        assertEquals(2, grid.columns());
        assertEquals(4, grid.children().size());
        assertTrue(grid.layoutJson().contains("\"columns\":2"),
                grid.layoutJson());
        assertThrows(IllegalArgumentException.class,
                () -> grid.columns(0));

        // All are PageGroups: locking + nested routing shared.
        for (PageGroup group : Arrays.asList(tabs, split, accordion, grid)) {
            assertFalse(group.isLocked(), group.id());
            group.locked(true);
            assertTrue(group.isLocked(), group.id());
        }
        String js = DashboardAssets.js();
        assertTrue(js.contains("group-tabs"), "tab bar");
        assertTrue(js.contains("wireGroupTabs"), "tab switching");
        assertTrue(js.contains("split-divider"), "split divider");
        assertTrue(js.contains("wireSplitDividers"), "divider drag");
        assertTrue(js.contains("accordion-head"), "accordion headers");
        assertTrue(js.contains("wireGroupAccordion"), "accordion toggle");
        assertTrue(DashboardAssets.css().contains(".page-group-split"));
    }

    @Test
    void panelMasonryGapSizeAndOffsets() {
        Page a = named("a");
        PanelPageGroup panel = new PanelPageGroup("pit3", "Pit")
                .columns(2)
                .place(a, 0, 0)
                .place(named("b"), 0, 1)
                .gap(24)
                .size(a, 420, 300)
                .offset(a, 120, -40);
        assertEquals(120, panel.placementOf("a").x());
        assertEquals(-40, panel.placementOf("a").y());
        assertEquals(0, panel.placementOf("b").x());
        String json = panel.layoutJson();
        assertTrue(json.contains("\"masonry\":true"), json);
        assertTrue(json.contains("\"gap\":24"), json);
        assertEquals(24, panel.gap());
        assertEquals(420, panel.placementOf("a").width());
        assertEquals(300, panel.placementOf("a").height());
        assertTrue(json.contains("\"width\":420"), json);
        assertTrue(json.contains("\"height\":300"), json);
        assertTrue(json.contains("\"x\":120"), json);
        assertTrue(json.contains("\"y\":-40"), json);
        // Re-placing keeps offset and size.
        panel.place(a, 1, 0);
        assertEquals(120, panel.placementOf("a").x());
        assertEquals(420, panel.placementOf("a").width());
        String js = DashboardAssets.js();
        assertTrue(js.contains("wireMasonry"), "masonry layout");
        assertTrue(js.contains("page-group-masonry"), "masonry columns");
        assertTrue(js.contains("masonry-placeholder"),
                "magnet snap placeholder");
        assertTrue(js.contains("data-resize"), "resize handles");
        assertTrue(DashboardAssets.css().contains("scrollbar-color"),
                "dark scrollbars");
        assertTrue(DashboardAssets.css().contains("::-webkit-scrollbar"),
                "dark webkit scrollbars");
        assertTrue(js.contains("auto-scroll"),
                "drag auto-scroll");
        assertTrue(js.contains("setDragImage"), "ghost fix");
        assertTrue(js.contains("wireSplitDividers"), "divider fix");
    }

    @Test
    void defaultPagesStillDriverStationGroup() {
        UtilDashboard dashboard = new UtilDashboard();
        dashboard.addDefaultPages();
        Page page = null;
        for (Page candidate : dashboard.pageList()) {
            if ("driverstation".equals(candidate.id())) {
                page = candidate;
            }
        }
        assertNotNull(page);
        assertTrue(page instanceof DriverStationPage);
        assertEquals(Arrays.asList("home", "driverstation", "logger"),
                Arrays.asList(
                        dashboard.pageList().get(0).id(),
                        dashboard.pageList().get(1).id(),
                        dashboard.pageList().get(2).id()));
        dashboard.removePage("driverstation");
    }

    @Test
    void duplicateAddDoesNotEvictOriginalChild() {
        SequentialPageGroup group = new SequentialPageGroup("g", "G");
        Page original = named("a");
        group.add(original);
        assertThrows(IllegalArgumentException.class,
                () -> group.add(named("a")));
        assertSame(original, group.child("a"),
                "rejected duplicate must not replace the original");
        assertThrows(IllegalArgumentException.class,
                () -> group.add(named("bad/id")));
        assertThrows(IllegalArgumentException.class,
                () -> group.add(group));
        SequentialPageGroup inner = new SequentialPageGroup("in", "In");
        SequentialPageGroup outer = new SequentialPageGroup("out", "Out");
        outer.add(inner);
        assertThrows(IllegalArgumentException.class,
                () -> inner.add(outer));
    }

    @Test
    void panelIdentityAndFlowFreeCell() {
        PanelPageGroup group = new PanelPageGroup("p", "P").columns(2);
        Page a = named("a");
        group.place(a, 0, 1);
        assertThrows(IllegalArgumentException.class,
                () -> group.place(named("a"), 1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> group.size(named("a"), 100, 100));
        // Flow add takes the first free cell (0,0), not the cell
        // implied by placements.size() (1,0).
        group.add(named("b"));
        assertEquals(0, group.placementOf("b").row());
        assertEquals(0, group.placementOf("b").column());
        group.add(named("c"));
        assertEquals(1, group.placementOf("c").row());
        assertEquals(0, group.placementOf("c").column());
    }
}
