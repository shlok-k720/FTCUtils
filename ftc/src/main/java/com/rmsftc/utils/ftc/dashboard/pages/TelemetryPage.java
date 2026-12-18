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
 * Live telemetry: whatever the robot code published through
 * {@code context().telemetry()}. Read-only — publishing stays in
 * robot code. Rendered by the web UI itself (built-in page type),
 * so {@link #html()} stays empty.
 *
 * <p>API: {@code GET /api/page/driverstation/telemetry/data} returns
 * {@code context().telemetry().toJson()}.
 */
public class TelemetryPage extends Page {

    @Override
    public String id() {
        return "telemetry";
    }

    @Override
    public String title() {
        return "Telemetry";
    }

    @Override
    public String description() {
        return "Live telemetry values from the robot.";
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public Response onApi(Request request) {
        String route = route(request);
        if (!route.isEmpty() && !"data".equals(route)) {
            return Response.notFound();
        }
        DashboardContext context = context();
        if (context == null || context.telemetry() == null) {
            return Response.json("{\"error\":\"telemetry unavailable\"}");
        }
        return Response.json(context.telemetry().toJson());
    }

    @Override
    public void onMessage(String message) {
        // Read-only page; nothing to do with client messages.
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
        // A full /api/page/driverstation/telemetry root path is the data route too.
        return "telemetry".equals(route) ? "" : route;
    }
}
