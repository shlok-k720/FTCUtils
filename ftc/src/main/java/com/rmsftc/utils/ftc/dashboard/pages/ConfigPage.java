package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.DashboardContext;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;

import java.util.Locale;

/**
 * A DriverStation panel (also usable as a standalone page if
 * added directly; by default it only appears inside
 * {@link DriverStationPage}).
 *
 * Live configuration editing, FTC Dashboard style. The config
 * registry ({@code context().config()}) owns the variables, their
 * validation/clamping, and the wire format; this page is a thin
 * shell over it. Rendered by the web UI itself (built-in page
 * type), so {@link #html()} stays empty.
 *
 * <ul>
 *   <li>{@code GET /api/page/driverstation/config/data} —
 *       {@code context().config().toJson()}</li>
 *   <li>{@code POST /api/page/driverstation/config/set} with
 *       {@code {"group":...,"name":...,"value":...}} — delegated
 *       untouched to {@code context().config().handleApi(request)},
 *       as is anything else, so the registry's routes work through
 *       this page unchanged. A successful set broadcasts the fresh
 *       config as a {@code "config"} message.</li>
 * </ul>
 */
public class ConfigPage extends Page {

    @Override
    public String id() {
        return "config";
    }

    @Override
    public String title() {
        return "Config";
    }

    @Override
    public String description() {
        return "View and edit live configuration variables.";
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public Response onApi(Request request) {
        DashboardContext context = context();
        if (context == null || context.config() == null) {
            return Response.json("{\"error\":\"config unavailable\"}");
        }
        String route = route(request);
        if ((route.isEmpty() || "data".equals(route))
                && !"POST".equalsIgnoreCase(request.method())) {
            return Response.json(context.config().toJson());
        }
        Response response = context.config().handleApi(request);
        if ("set".equals(route) && response != null
                && response.status() < 400) {
            context.broadcast("config", context.config().toJson());
        }
        return response;
    }

    @Override
    public void onMessage(String message) {
        // Edits go through the API so the config registry can answer
        // with validation results; messages have nothing to add.
    }

    /** Last path segment, lower-cased; "" for the page root. */
    private static String route(Request request) {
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
        // A full /api/page/driverstation/config root path is the data route too.
        return "config".equals(route) ? "" : route;
    }
}
