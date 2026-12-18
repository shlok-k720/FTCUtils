package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.DashboardContext;
import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The DriverStation page: OpMode control, telemetry, graph, config,
 * and logcat as panels on one page ({@code /driverstation}), the way
 * the FTC Driver Station app puts driving controls and telemetry on
 * one screen. Home and Log Files stay separate pages; this is one of
 * the three default pages {@code addDefaultPages()} installs.
 *
 * <p>Each panel is the same component class that used to be a
 * standalone default page ({@link OpModePage}, {@link TelemetryPage},
 * {@link GraphPage}, {@link ConfigPage}, {@link LogcatPage}); they
 * keep working if added directly with {@code addPage(...)}, but by
 * default they only appear here, as sections of this page. The web UI
 * renders the five known panels by id; a custom panel set (see
 * {@link #DriverStationPage(Page...)}) is routed to but not rendered
 * by the built-in UI.
 *
 * <p>API: panel routes nest under this page —
 * {@code /api/page/driverstation/<panel>/...} is handed to that panel
 * with the panel-relative sub-path, so e.g.
 * {@code POST /api/page/driverstation/opmodes/start},
 * {@code GET /api/page/driverstation/telemetry/data}, and
 * {@code POST /api/page/driverstation/config/set} behave exactly as
 * the old standalone page routes did. {@code GET
 * /api/page/driverstation/data} lists the panels.
 *
 * <p>WebSocket messages address a panel with a {@code "panel"} field
 * ({@code {"page":"driverstation","panel":"opmodes",
 * "action":"start"}}); a message addressed to an old panel id
 * ({@code {"page":"opmodes",...}}) is also routed here when no
 * standalone page has that id. With no panel named, an
 * {@code init}/{@code start}/{@code stop} action goes to the OpModes
 * panel and anything else is offered to every panel (the old
 * broadcast-to-all-pages behavior, so a bare {@code "clear"} still
 * clears both logcat and graph).
 */
public class DriverStationPage extends Page {

    /** Panel ids in display order. */
    public static final List<String> PANEL_IDS = Collections.unmodifiableList(
            Arrays.asList("opmodes", "telemetry", "graph", "config", "logcat"));

    private final Map<String, Page> panelsById =
            new LinkedHashMap<String, Page>();

    /** The five built-in panels: OpModes, Telemetry, Graph, Config, Logcat. */
    public DriverStationPage() {
        this(new OpModePage(), new TelemetryPage(), new GraphPage(),
                new ConfigPage(), new LogcatPage());
    }

    /**
     * A DriverStation over a custom panel set, in the given order.
     * Panel ids must be unique and non-empty.
     */
    public DriverStationPage(Page... panels) {
        if (panels == null || panels.length == 0) {
            throw new IllegalArgumentException(
                    "DriverStationPage needs at least one panel");
        }
        for (Page panel : panels) {
            if (panel == null || panel.id() == null
                    || panel.id().trim().isEmpty()) {
                throw new IllegalArgumentException(
                        "panel with no id: " + panel);
            }
            if (panelsById.put(panel.id(), panel) != null) {
                throw new IllegalArgumentException(
                        "duplicate panel id \"" + panel.id() + "\"");
            }
        }
    }

    @Override
    public String id() {
        return "driverstation";
    }

    @Override
    public String title() {
        return "DriverStation";
    }

    @Override
    public String description() {
        return "OpModes, telemetry, graph, config, and logcat on one page.";
    }

    @Override
    public int order() {
        return 10;
    }

    /** The panels, in display order. */
    public List<Page> panels() {
        return Collections.unmodifiableList(
                new ArrayList<Page>(panelsById.values()));
    }

    /** One panel by id ({@code "opmodes"}, {@code "config"}, …), or null. */
    public Page panel(String panelId) {
        return panelId == null ? null : panelsById.get(panelId);
    }

    /** True if {@code id} names one of this page's panels. */
    public boolean hasPanel(String id) {
        return id != null && panelsById.containsKey(id);
    }

    /**
     * Attaches every panel to the same dashboard, so panel code sees
     * the same {@link DashboardContext} it would as a standalone page
     * (the logcat panel needs it to stream lines live).
     */
    @Override
    public void onAttach() {
        DashboardContext context = context();
        if (context == null) {
            return;
        }
        for (Page panel : panelsById.values()) {
            panel.attach(context);
        }
    }

    /** Detaches every panel (releases the logcat sink, etc.). */
    @Override
    public void onDetach() {
        for (Page panel : panelsById.values()) {
            try {
                panel.detach();
            } catch (RuntimeException ignored) {
                // One panel must not keep the rest attached.
            }
        }
    }

    @Override
    public Response onApi(Request request) {
        if (request == null) {
            return Response.notFound();
        }
        // Route on subPath: it is the same on the server's first offer
        // and its full-path retry, so a panel handler never sees the
        // request under two different shapes.
        String sub = request.subPath == null ? "/" : request.subPath;
        String prefix = "/api/page/driverstation";
        if (sub.equals(prefix)) {
            sub = "/";
        } else if (sub.startsWith(prefix + "/")) {
            sub = sub.substring(prefix.length());
        }
        while (sub.length() > 1 && sub.endsWith("/")) {
            sub = sub.substring(0, sub.length() - 1);
        }
        if ("/".equals(sub) || "/data".equals(sub)) {
            if (!"GET".equalsIgnoreCase(request.method())
                    && !"HEAD".equalsIgnoreCase(request.method())) {
                return Response.notFound();
            }
            return Response.json(dataJson());
        }
        int slash = sub.indexOf('/', 1);
        String panelId = slash < 0 ? sub.substring(1)
                : sub.substring(1, slash);
        Page panel = panelsById.get(panelId);
        if (panel == null) {
            return Response.json(404, Json.obj()
                    .put("error", "no such panel: " + panelId).build());
        }
        if (!panel.hasContext() && hasContext()) {
            panel.attach(context());
        }
        String panelSubPath = slash < 0 ? "/" : sub.substring(slash);
        return panel.onApi(new Request(request.method, panelSubPath,
                request.fullPath, panelSubPath, request.query,
                request.headers, request.body));
    }

    /** {@code {"id":"driverstation","panels":[{id,title,description}…]}} */
    public String dataJson() {
        StringBuilder out = new StringBuilder(
                "{\"id\":\"driverstation\",\"panels\":[");
        boolean first = true;
        for (Page panel : panelsById.values()) {
            if (!first) {
                out.append(',');
            }
            first = false;
            out.append(Json.obj()
                    .put("id", panel.id())
                    .put("title", panel.title())
                    .put("description", panel.description() == null
                            ? "" : panel.description())
                    .build());
        }
        return out.append("]}").toString();
    }

    @Override
    public void onMessage(String message) {
        if (message == null) {
            return;
        }
        if (!hasContext()) {
            return;
        }
        String panelId = null;
        String trimmed = message.trim();
        if (trimmed.startsWith("{")) {
            panelId = Json.getString(trimmed, "panel", null);
            if (panelId == null) {
                // Old addressing: {"page":"opmodes",...} routed here
                // because no standalone page has that id.
                String page = Json.getString(trimmed, "page", null);
                if (page != null && panelsById.containsKey(page)) {
                    panelId = page;
                }
            }
            if (panelId == null) {
                String action = Json.getString(trimmed, "action", null);
                if (action != null) {
                    String lower = action.toLowerCase(Locale.ROOT);
                    if ("init".equals(lower) || "start".equals(lower)
                            || "stop".equals(lower)) {
                        panelId = "opmodes";
                    }
                }
            }
        }
        if (panelId != null) {
            Page panel = panelsById.get(panelId);
            if (panel != null) {
                if (!panel.hasContext()) {
                    panel.attach(context());
                }
                panel.onMessage(message);
            }
            return;
        }
        // No panel named: offer to every panel, as a broadcast
        // message used to reach every standalone page.
        for (Page panel : panelsById.values()) {
            try {
                if (!panel.hasContext()) {
                    panel.attach(context());
                }
                panel.onMessage(message);
            } catch (RuntimeException ignored) {
                // One panel must not break delivery to the rest.
            }
        }
    }
}
