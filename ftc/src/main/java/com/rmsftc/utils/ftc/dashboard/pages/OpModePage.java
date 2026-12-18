package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.DashboardContext;
import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;

import java.util.Locale;

/**
 * A DriverStation panel (also usable as a standalone page if
 * added directly; by default it only appears inside
 * {@link DriverStationPage}).
 *
 * Lists the robot's OpModes and drives the active one, the way the
 * FTC Dashboard OpMode panel does: pick a name, Init, Start, Stop.
 * All state lives in {@code context().opModes()}; this page only
 * forwards requests to it. Rendered by the web UI itself (built-in
 * page type), so {@link #html()} stays empty.
 *
 * <p>API:
 * <ul>
 *   <li>{@code GET /api/page/driverstation/opmodes/data} —
 *       {@code context().opModes().toJson()}</li>
 *   <li>{@code POST /api/page/driverstation/opmodes/init} — body
 *       {@code {"name":"RedAuto"}} (or {@code ?name=RedAuto}, or the
 *       bare name as the body)</li>
 *   <li>{@code POST /api/page/driverstation/opmodes/start} /
 *       {@code POST /api/page/driverstation/opmodes/stop}</li>
 * </ul>
 * Actions answer with the fresh {@code data} payload and broadcast
 * it as an {@code "opmode"} message so other clients update too.
 * WebSocket messages {@code {"action":"init","name":"RedAuto"}},
 * {@code "init:RedAuto"}, {@code "start"}, and {@code "stop"} do
 * the same.
 */
public class OpModePage extends Page {

    /**
     * Serializes init/start/stop across every OpModePage
     * instance (standalone + DriverStation panel) and every
     * connection thread: without it, a Stop pressed after an
     * Init could be processed first on another thread, and the
     * Init would then land after it — leaving an OpMode
     * init'ed/running that the user just stopped.
     */
    private static final Object ACTION_LOCK = new Object();

    @Override
    public String id() {
        return "opmodes";
    }

    @Override
    public String title() {
        return "OpModes";
    }

    @Override
    public String description() {
        return "Init, start, and stop OpModes from the browser.";
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public Response onApi(Request request) {
        DashboardContext context = context();
        if (context == null || context.opModes() == null) {
            return Response.json("{\"error\":\"opmodes unavailable\"}");
        }
        String route = route(request);
        if (route.isEmpty() || "data".equals(route)) {
            return Response.json(context.opModes().toJson());
        }
        if (!"POST".equalsIgnoreCase(request.method())
                || !isAction(route)) {
            return Response.notFound();
        }
        // A known action that the robot refuses (no event loop yet,
        // unknown name, start with nothing init'ed) answers with the
        // current state plus "ok":false, so the UI does not toast
        // "Started" for a start that never happened.
        boolean ok = perform(route, nameOf(request));
        String json = context.opModes().toJson();
        context.broadcast("opmode", json);
        return Response.json(withOk(json, ok));
    }

    @Override
    public void onMessage(String message) {
        if (message == null) {
            return;
        }
        String trimmed = message.trim();
        boolean acted;
        if (trimmed.startsWith("{")) {
            String action = Json.getString(trimmed, "action", null);
            if (action == null) {
                return;
            }
            acted = perform(action.toLowerCase(Locale.ROOT),
                    Json.getString(trimmed, "name", null));
        } else {
            int colon = trimmed.indexOf(':');
            if (colon > 0) {
                acted = perform(trimmed.substring(0, colon).toLowerCase(Locale.ROOT),
                        trimmed.substring(colon + 1).trim());
            } else {
                acted = perform(trimmed.toLowerCase(Locale.ROOT), null);
            }
        }
        DashboardContext context = context();
        if (context != null && context.opModes() != null) {
            context.broadcast("opmode",
                    withOk(context.opModes().toJson(), acted));
        }
    }

    /** Inserts {@code "ok":...} as the first field of a JSON object. */
    public static String withOk(String json, boolean ok) {
        if (json == null || !json.startsWith("{")) {
            return "{\"ok\":" + ok + "}";
        }
        return "{\"ok\":" + ok + (json.length() > 2 ? "," : "")
                + json.substring(1);
    }

    private static boolean isAction(String route) {
        return "init".equals(route) || "start".equals(route)
                || "stop".equals(route);
    }

    /**
     * Runs one action ({@code init}/{@code start}/{@code stop})
     * against the context. Returns the OpMode control's verdict;
     * false for an unknown action, a missing OpMode name on init,
     * or no attached context.
     */
    public boolean perform(String action, String name) {
        DashboardContext context = context();
        if (context == null || context.opModes() == null || action == null) {
            return false;
        }
        synchronized (ACTION_LOCK) {
            switch (action) {
                case "init":
                    if (name == null || name.isEmpty()) {
                        return false;
                    }
                    return context.opModes().init(name);
                case "start":
                    return context.opModes().start();
                case "stop":
                    return context.opModes().stop();
                default:
                    return false;
            }
        }
    }

    /**
     * The OpMode name a request carries: {@code ?name=} /
     * {@code ?opmode=} or a JSON body's {@code "name"} field (via
     * {@link Request#param}), then a bare non-JSON body. Null when
     * there is none.
     */
    static String nameOf(Request request) {
        if (request == null) {
            return null;
        }
        String name = request.param("name");
        if (name == null || name.isEmpty()) {
            name = request.param("opmode");
        }
        if (name != null && !name.isEmpty()) {
            return name;
        }
        return nameOfBody(request.body());
    }

    /** {@link #nameOf(Request)} for a raw body. */
    public static String nameOfBody(String body) {
        if (body == null) {
            return null;
        }
        String trimmed = body.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (!trimmed.startsWith("{")) {
            return trimmed;
        }
        String name = Json.getString(trimmed, "name", null);
        if (name == null || name.isEmpty()) {
            name = Json.getString(trimmed, "opmode", null);
        }
        return name == null || name.isEmpty() ? null : name;
    }

    /** Last path segment, lower-cased; "" for the page root. */
    static String route(Request request) {
        if (request == null || request.path() == null) {
            return "";
        }
        String path = request.path();
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        int slash = path.lastIndexOf('/');
        if (slash >= 0) {
            path = path.substring(slash + 1);
        }
        String route = path.toLowerCase(Locale.ROOT);
        // A full /api/page/driverstation/opmodes root path is the data route too.
        return "opmodes".equals(route) ? "" : route;
    }
}
