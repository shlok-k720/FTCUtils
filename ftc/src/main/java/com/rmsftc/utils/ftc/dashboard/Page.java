package com.rmsftc.utils.ftc.dashboard;

/**
 * One dashboard page.
 *
 * <p>A page has a URL-safe {@link #id()} (it becomes {@code /<id>} in the
 * browser and {@code /api/page/<id>/...} for API calls) and a
 * {@link #title()} shown in the sidebar. Beyond that a page can:
 *
 * <ul>
 *   <li>supply a custom HTML fragment via {@link #html()} — the web UI
 *       injects it into the page body (built-in page types are rendered
 *       by the UI itself and leave this empty);</li>
 *   <li>answer API calls via {@link #onApi(Request)} — return
 *       {@code null} to decline (the server then answers 404);</li>
 *   <li>receive WebSocket messages via {@link #onMessage(String)}.</li>
 * </ul>
 *
 * <p>When the page is added to a dashboard, {@link #attach} stores the
 * {@link DashboardContext} so page code can reach the OpMode control,
 * telemetry, config, graphs, and broadcast/navigate — see
 * {@link #context()}.
 *
 * <p>When the page is removed or replaced, the dashboard calls
 * {@link #onDetach()} so it can release global registrations.
 *
 * <p>Handlers run on server threads, never the OpMode loop thread; keep
 * them quick and thread-safe.
 */
public abstract class Page {

    private volatile DashboardContext context;

    /**
     * URL-safe page id, e.g. {@code "battery"}: letters, digits,
     * {@code -} or {@code _}, starting with a letter or digit (enforced
     * by {@link UtilDashboard#addPage(Page)}). Must be unique per
     * dashboard and must return the same value every call — return a
     * constant, not a field that changes. The default pages use
     * {@code home}, {@code driverstation}, and {@code logger};
     * reusing one of those ids replaces that default page. The
     * DriverStation panels keep their old ids ({@code opmodes},
     * {@code telemetry}, {@code graph}, {@code config},
     * {@code logcat}) inside that page, so adding a page with one of
     * those ids adds a standalone page next to the DriverStation.
     */
    public abstract String id();

    /** Sidebar / heading title, e.g. {@code "Telemetry"}. */
    public abstract String title();

    /** One-line description shown under the title and on the home page. */
    public String description() {
        return "";
    }

    /** Optional short icon glyph shown next to the title in the sidebar. */
    public String icon() {
        return "";
    }

    /**
     * Sidebar sort key; lower sorts first, ties keep insertion order.
     * The default pages use 0 (home), 10 (driverstation), and 60
     * (logger), so the default here (100) puts custom pages after
     * them; override with e.g. 25 to sit between two default pages.
     */
    public int order() {
        return 100;
    }

    /**
     * Custom HTML fragment injected into the page body by the web UI.
     * Empty (the default) means the UI renders this page itself — true
     * for the built-in page types. The fragment may include inline
     * {@code <script>} / {@code <style>}; scripts are re-executed after
     * injection.
     */
    public String html() {
        return "";
    }

    /**
     * Handles {@code /api/page/<id>/...} requests. Route on
     * {@code request.subPath} — the part after the page id (e.g.
     * {@code "/data"}); it means the same thing on every call. Return
     * {@code null} to decline.
     *
     * <p>Declining (returning {@code null}, or a 404 for GET/HEAD) makes the
     * server offer the request a second time with
     * {@code request.path} set to the full path (see {@link Request}),
     * so a handler with side effects (e.g. a POST that moves a motor)
     * must not act and then decline, or it will run twice. Any other
     * non-null response (including a 404 to a POST) is final.
     */
    public Response onApi(Request request) {
        return null;
    }

    /**
     * Receives a WebSocket text message (JSON) addressed to this page
     * ({@code {"page":"<id>", …}}) or broadcast to all pages — messages
     * with no {@code page} field go to <em>every</em> page, so check the
     * fields before acting:
     *
     * <pre>{@code
     * public void onMessage(String json) {
     *     if ("reset".equals(Json.getString(json, "action", ""))) {
     *         // ... runs on a server thread, not the OpMode loop
     *     }
     * }
     * }</pre>
     */
    public void onMessage(String json) {
    }

    /** Called by the dashboard when the page is added. Do not call directly. */
    public final void attach(DashboardContext context) {
        this.context = context;
        onAttach();
    }

    /**
     * Called after {@link #attach} stored the context, so
     * {@link #context()} is usable here. Override to register
     * anything that needs the dashboard (a log sink that broadcasts,
     * child panels to attach). Must be idempotent — a page can be
     * attached again after a detach — and must not throw. Default:
     * no-op.
     */
    public void onAttach() {
    }

    /**
     * Called by the dashboard when this page is removed or replaced by
     * another page with the same id. Override to release anything the
     * page registered globally (a log sink, a listener, a thread) so a
     * discarded page does not keep receiving events. Default: no-op.
     * Must be idempotent and must not throw; the dashboard isolates
     * failures anyway. Not called on dashboard stop — pages stay
     * attached across a stop/start cycle.
     */
    public void onDetach() {
    }

    /**
     * Dashboard-side detach: runs {@link #onDetach()}, then clears
     * the context. Do not call directly (composite pages such as the
     * DriverStation detach their panels this way).
     */
    public final void detach() {
        try {
            onDetach();
        } finally {
            context = null;
        }
    }

    /**
     * The dashboard this page belongs to, or {@code null} before the page
     * is added — so do not call this from the page constructor; it is
     * only safe inside {@link #html()}, {@link #onApi(Request)}, and
     * {@link #onMessage(String)} (check {@link #hasContext()} if unsure).
     */
    protected final DashboardContext context() {
        return context;
    }

    /** True once {@link #attach} has run (and not since detached). */
    public final boolean hasContext() {
        return context != null;
    }

    @Override
    public String toString() {
        return "Page{" + id() + "}";
    }
}
