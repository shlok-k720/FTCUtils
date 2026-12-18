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
 * Plotting for numeric series the robot code records through
 * {@code context().graphs()} (shooter RPM, heading error, loop
 * time, ...). The graph registry owns the samples and the wire
 * format; the web UI draws them (built-in page type), so
 * {@link #html()} stays empty.
 *
 * <p>API:
 * <ul>
 *   <li>{@code GET /api/page/driverstation/graph/data} —
 *       {@code context().graphs().toJson()}</li>
 *   <li>{@code POST /api/page/driverstation/graph/clear} —
 *       {@code context().graphs().clear()} (one series with
 *       {@code ?name=...} / {@code {"name":...}}), answering with
 *       the fresh payload and broadcasting it as {@code "graph"}.
 *       The WebSocket message {@code "clear"} does the same.</li>
 * </ul>
 */
public class GraphPage extends Page {

    @Override
    public String id() {
        return "graph";
    }

    @Override
    public String title() {
        return "Graph";
    }

    @Override
    public String description() {
        return "Plots of recorded numeric series.";
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public Response onApi(Request request) {
        DashboardContext context = context();
        if (context == null || context.graphs() == null) {
            return Response.json("{\"error\":\"graphs unavailable\"}");
        }
        String route = route(request);
        if (route.isEmpty() || "data".equals(route)) {
            return Response.json(context.graphs().toJson());
        }
        if ("clear".equals(route)
                && "POST".equalsIgnoreCase(request.method())) {
            clear(request.param("name"));
            String json = context.graphs().toJson();
            context.broadcast("graph", json);
            return Response.json(json);
        }
        return Response.notFound();
    }

    @Override
    public void onMessage(String message) {
        if (message != null && "clear".equals(message.trim())) {
            DashboardContext context = context();
            if (context != null && context.graphs() != null) {
                clear(null);
                context.broadcast("graph", context.graphs().toJson());
            }
        }
    }

    private void clear(String seriesName) {
        if (seriesName == null || seriesName.isEmpty()) {
            context().graphs().clear();
        } else {
            context().graphs().clear(seriesName);
        }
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
        // A full /api/page/driverstation/graph root path is the data route too.
        return "graph".equals(route) ? "" : route;
    }
}
