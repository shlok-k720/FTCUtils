package com.rmsftc.utils.ftc.dashboard;

/**
 * A {@link PageGroup} laying children out in a uniform grid:
 * every panel the same size, flowing row-major — unlike
 * {@link PanelPageGroup}, where each panel has an explicit
 * row/column and may span. Good for a wall of small panels
 * (status cards, per-motor telemetry, camera notes).
 *
 * <pre>{@code
 * dashboard.addPage(new GridPageGroup("status", "Status")
 *         .columns(3)
 *         .add(new TelemetryPage())
 *         .add(new GraphPage())
 *         .add(new LogcatPage()));
 * }</pre>
 *
 * <p>Unless locked, panels can be dragged to reorder; the
 * order persists per browser. On narrow screens the grid
 * collapses to one column.
 */
public class GridPageGroup extends PageGroup {

    private int columns = 3;

    public GridPageGroup(String id, String title, Page... children) {
        super(id, title, children);
    }

    /** Grid column count (default 3). Fluent. */
    public GridPageGroup columns(int columns) {
        if (columns <= 0) {
            throw new IllegalArgumentException("columns <= 0");
        }
        this.columns = columns;
        return this;
    }

    @Override
    public int columns() {
        return columns;
    }

    @Override
    public String layoutType() {
        return "grid";
    }

    @Override
    public GridPageGroup add(Page child) {
        super.add(child);
        return this;
    }

    @Override
    public GridPageGroup locked(boolean locked) {
        super.locked(locked);
        return this;
    }

    @Override
    public GridPageGroup description(String description) {
        super.description(description);
        return this;
    }

    @Override
    public GridPageGroup icon(String icon) {
        super.icon(icon);
        return this;
    }

    @Override
    public GridPageGroup order(int order) {
        super.order(order);
        return this;
    }
}
