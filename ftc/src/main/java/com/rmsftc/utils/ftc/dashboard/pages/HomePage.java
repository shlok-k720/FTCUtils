package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.DashboardContext;
import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;
import com.rmsftc.utils.ftc.dashboard.UtilDashboard;

import java.util.Locale;

/**
 * The dashboard landing page: title, subtitle, and a link to every
 * registered page. Rendered by the web UI itself (built-in page
 * type), so {@link #html()} stays empty; this class only answers
 * the data API.
 *
 * <p>API: {@code GET /api/page/home/data} returns
 * {@code {"title":...,"subtitle":...,"pages":[{"id":...,
 * "title":...,"description":...,"icon":...,"order":...}, ...]}},
 * with the page list from {@code context().pages()}.
 */
public class HomePage extends Page {

    private volatile String dashboardTitle;
    private volatile String dashboardSubtitle;

    public HomePage() {
        this("UtilDashboard", "");
    }

    public HomePage(String title, String subtitle) {
        this.dashboardTitle = title == null || title.isEmpty()
                ? "UtilDashboard" : title;
        this.dashboardSubtitle = subtitle == null ? "" : subtitle;
    }

    /** Dashboard title shown on the home page (branding, not the sidebar label). */
    public String dashboardTitle() {
        return dashboardTitle;
    }

    public void setDashboardTitle(String title) {
        this.dashboardTitle = title == null || title.isEmpty()
                ? "UtilDashboard" : title;
    }

    public String dashboardSubtitle() {
        return dashboardSubtitle;
    }

    public void setDashboardSubtitle(String subtitle) {
        this.dashboardSubtitle = subtitle == null ? "" : subtitle;
    }

    @Override
    public String id() {
        return "home";
    }

    @Override
    public String title() {
        return "Home";
    }

    @Override
    public String description() {
        return "Dashboard overview and page index.";
    }

    @Override
    public int order() {
        return 0;
    }

    @Override
    public Response onApi(Request request) {
        String route = route(request);
        if (!route.isEmpty() && !"data".equals(route)) {
            return Response.notFound();
        }
        return Response.json(dataJson());
    }

    @Override
    public void onMessage(String message) {
        // No live controls on the home page; navigation is the
        // shell's job (DashboardContext.navigate).
    }

    /** The {@code data} payload, as JSON. */
    public String dataJson() {
        // The dashboard's own branding wins over this page's
        // constructor values (addDefaultPages constructs a bare
        // HomePage; the title was set on the dashboard).
        String title = dashboardTitle;
        String subtitle = dashboardSubtitle;
        DashboardContext attached = context();
        if (attached instanceof UtilDashboard) {
            UtilDashboard dashboard = (UtilDashboard) attached;
            if (dashboard.getTitle() != null
                    && !dashboard.getTitle().isEmpty()) {
                title = dashboard.getTitle();
            }
            if (dashboard.getSubtitle() != null) {
                subtitle = dashboard.getSubtitle();
            }
        }
        StringBuilder json = new StringBuilder();
        json.append("{\"title\":").append(Json.quote(title))
                .append(",\"subtitle\":").append(Json.quote(subtitle))
                .append(",\"pages\":[");
        DashboardContext context = context();
        boolean first = true;
        if (context != null && context.pages() != null
                && context.pages().pages() != null) {
            for (Page page : context.pages().pages()) {
                if (page == null) {
                    continue;
                }
                if (!first) {
                    json.append(',');
                }
                first = false;
                json.append("{\"id\":").append(Json.quote(page.id()))
                        .append(",\"title\":").append(Json.quote(page.title()))
                        .append(",\"description\":")
                        .append(Json.quote(page.description()))
                        .append(",\"icon\":").append(Json.quote(page.icon()))
                        .append(",\"order\":").append(page.order())
                        .append('}');
            }
        }
        return json.append("]}").toString();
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
        // A full /api/page/home root path is the data route too.
        return "home".equals(route) ? "" : route;
    }
}
