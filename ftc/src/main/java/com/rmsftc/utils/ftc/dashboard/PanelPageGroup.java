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
 * <p>Rows and columns are zero-based and only set each panel's
 * <em>home</em> position and width. The space itself is
 * freeform: every panel also has an x/y pixel offset from home
 * ({@link #offset(Page, int, int)}), and unless locked,
 * browsers drag panels anywhere — no cells, no swapping, other
 * panels do not move. Dragging snaps to neighbouring panel
 * edges plus the constant {@link #GAP_PX} gap, auto-scrolls
 * near the viewport edges, and the offsets persist per browser
 * (see {@link PageGroup}); Reset returns to the code layout.
 * Children added without {@link #place} flow row-major. On
 * narrow screens panels stack in placement order and offsets
 * are ignored.
 */
public class PanelPageGroup extends PageGroup {

    /** Constant gap (px) between neighbouring panels; drag
     *  snapping aligns to neighbour edges plus this gap. */
    public static final int GAP_PX = 18;

    /** Where one child sits: home grid cell + freeform offset. */
    public static final class Placement {
        private final String pageId;
        private final int row;
        private final int column;
        private final int rowSpan;
        private final int columnSpan;
        private final int x;
        private final int y;

        Placement(String pageId, int row, int column,
                  int rowSpan, int columnSpan) {
            this(pageId, row, column, rowSpan, columnSpan, 0, 0);
        }

        Placement(String pageId, int row, int column,
                  int rowSpan, int columnSpan, int x, int y) {
            this.pageId = pageId;
            this.row = row;
            this.column = column;
            this.rowSpan = rowSpan;
            this.columnSpan = columnSpan;
            this.x = x;
            this.y = y;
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

        /** Freeform x offset (px) from the home position. */
        public int x() {
            return x;
        }

        /** Freeform y offset (px) from the home position. */
        public int y() {
            return y;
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
            Placement old = placements.get(child.id());
            placements.put(child.id(), new Placement(
                    child.id(), row, column, rowSpan, columnSpan,
                    old == null ? 0 : old.x, old == null ? 0 : old.y));
        }
        return this;
    }

    /**
     * Sets a child's freeform x/y pixel offset from its home
     * position (adding it first if needed). This is the code
     * layout browsers start from; dragging updates the offset
     * per browser without touching this. Fluent.
     */
    public PanelPageGroup offset(Page child, int x, int y) {
        if (child == null) {
            throw new IllegalArgumentException("null child page");
        }
        if (!hasChild(child.id())) {
            add(child);
        }
        synchronized (placements) {
            Placement old = placements.get(child.id());
            placements.put(child.id(), new Placement(child.id(),
                    old.row, old.column, old.rowSpan, old.columnSpan,
                    x, y));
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
    protected String layoutExtraJson() {
        return "\"gap\":" + GAP_PX + ",\"freeform\":true";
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
                + ",\"columnSpan\":" + placement.columnSpan
                + ",\"x\":" + placement.x
                + ",\"y\":" + placement.y;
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
