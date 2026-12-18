package com.rmsftc.utils.ftc.dashboard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A {@link PageGroup} whose children sit in a grid: each panel
 * is placed at a row/column, optionally spanning several rows
 * or columns. The DriverStation is one of these (OpModes
 * top-left, Config top-right, Graph bottom-left, Telemetry
 * bottom-right, Logcat full-width below).
 *
 * <pre>{@code
 * dashboard.addPage(new PanelPageGroup("pit", "Pit")
 *         .columns(2)
 *         .place(new OpModePage(), 0, 0)
 *         .place(new ConfigPage(), 0, 1)
 *         .place(new LogcatPage(), 1, 0, 1, 2)); // full width
 * }</pre>
 *
 * <p>Rows and columns are zero-based. Children added without
 * {@link #place} (constructor varargs, {@link #add}) flow
 * row-major into the grid. On narrow screens the grid collapses
 * to a single column in placement order. Unless locked,
 * browsers can drag panels to rearrange them; spans stay with
 * their panel and the arrangement persists per browser
 * (see {@link PageGroup}).
 */
public class PanelPageGroup extends PageGroup {

    /** Where one child sits in the grid. */
    public static final class Placement {
        private final String pageId;
        private final int row;
        private final int column;
        private final int rowSpan;
        private final int columnSpan;

        Placement(String pageId, int row, int column,
                  int rowSpan, int columnSpan) {
            this.pageId = pageId;
            this.row = row;
            this.column = column;
            this.rowSpan = rowSpan;
            this.columnSpan = columnSpan;
        }

        public String pageId() {
            return pageId;
        }

        public int row() {
            return row;
        }

        public int column() {
            return column;
        }

        public int rowSpan() {
            return rowSpan;
        }

        public int columnSpan() {
            return columnSpan;
        }
    }

    private final Map<String, Placement> placements =
            new LinkedHashMap<String, Placement>();
    private int columns = 2;

    public PanelPageGroup(String id, String title, Page... children) {
        super(id, title);
        if (children != null) {
            for (Page child : children) {
                add(child);
            }
        }
    }

    /** Grid column count (default 2). Fluent. */
    public PanelPageGroup columns(int columns) {
        if (columns <= 0) {
            throw new IllegalArgumentException("columns <= 0");
        }
        this.columns = columns;
        return this;
    }

    @Override
    public int columns() {
        int needed = columns;
        synchronized (placements) {
            for (Placement placement : placements.values()) {
                needed = Math.max(needed,
                        placement.column + placement.columnSpan);
            }
        }
        return needed;
    }

    /** Places a child at {@code row}/{@code column} (zero-based), span 1×1. */
    public PanelPageGroup place(Page child, int row, int column) {
        return place(child, row, column, 1, 1);
    }

    /**
     * Places a child in the grid, adding it first if it is not
     * already a child. Re-placing an existing child moves it.
     */
    public PanelPageGroup place(Page child, int row, int column,
                                int rowSpan, int columnSpan) {
        if (child == null) {
            throw new IllegalArgumentException("null child page");
        }
        if (row < 0 || column < 0 || rowSpan <= 0 || columnSpan <= 0) {
            throw new IllegalArgumentException(
                    "bad placement row=" + row + " column=" + column
                            + " rowSpan=" + rowSpan
                            + " columnSpan=" + columnSpan);
        }
        if (!hasChild(child.id())) {
            super.add(child);
        }
        synchronized (placements) {
            placements.put(child.id(), new Placement(
                    child.id(), row, column, rowSpan, columnSpan));
        }
        return this;
    }

    /**
     * Adds a child flowing row-major after the placed ones:
     * first free cell scanning rows left to right.
     */
    @Override
    public PanelPageGroup add(Page child) {
        super.add(child);
        synchronized (placements) {
            if (!placements.containsKey(child.id())) {
                int index = placements.size();
                placements.put(child.id(), new Placement(child.id(),
                        index / columns, index % columns, 1, 1));
            }
        }
        return this;
    }

    /** Every child's placement, in child order. */
    public List<Placement> placements() {
        List<Placement> out = new ArrayList<Placement>();
        for (Page child : children()) {
            Placement placement = placementOf(child.id());
            if (placement != null) {
                out.add(placement);
            }
        }
        return Collections.unmodifiableList(out);
    }

    /** One child's placement, or null if it has none. */
    public Placement placementOf(String pageId) {
        synchronized (placements) {
            return placements.get(pageId);
        }
    }

    @Override
    public String layoutType() {
        return "panel";
    }

    @Override
    protected String childLayoutJson(Page child) {
        Placement placement = placementOf(child.id());
        if (placement == null) {
            return "";
        }
        return "\"row\":" + placement.row
                + ",\"column\":" + placement.column
                + ",\"rowSpan\":" + placement.rowSpan
                + ",\"columnSpan\":" + placement.columnSpan;
    }

    @Override
    public PanelPageGroup locked(boolean locked) {
        super.locked(locked);
        return this;
    }

    @Override
    public PanelPageGroup description(String description) {
        super.description(description);
        return this;
    }

    @Override
    public PanelPageGroup icon(String icon) {
        super.icon(icon);
        return this;
    }

    @Override
    public PanelPageGroup order(int order) {
        super.order(order);
        return this;
    }
}
