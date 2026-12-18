package com.rmsftc.utils.ftc.dashboard;

/**
 * What a {@link Page} can reach on its dashboard: the OpMode control,
 * dashboard telemetry, page control, config registry, graph registry,
 * and the ability to push messages to connected browsers.
 *
 * <p>{@link UtilDashboard} implements this; pages get it via
 * {@link Page#context()} after being added.
 */
public interface DashboardContext {

    /** OpMode list / init / start / stop control. */
    OpModeControl opModes();

    /** Key/value telemetry shown on the telemetry page. */
    DashboardTelemetry telemetry();

    /**
     * Page control (list/look up pages, navigate, redirect) — note this
     * returns a {@link PageControl}, not a {@code List<Page>}; use
     * {@code pages().pages()} for the list.
     */
    PageControl pages();

    /** Editable config values shown on the config page. */
    ConfigRegistry config();

    /** Named numeric series shown on the graph page. */
    GraphRegistry graphs();

    /**
     * Pushes a message to every connected browser. {@code jsonPayload}
     * is embedded as JSON when it looks like an object/array, otherwise
     * sent as a JSON string. The wire form is
     * {@code {"type":<type>,"payload":<payload>}}.
     */
    void broadcast(String type, String jsonPayload);

    /** Tells every connected browser to show the given page. */
    void navigate(String pageId);
}
