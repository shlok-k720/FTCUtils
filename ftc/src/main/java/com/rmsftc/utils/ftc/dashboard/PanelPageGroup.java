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
 * <p>Layout is <b>independent columns</b> (masonry), not rows:
 * each column stacks its panels with the fixed {@link #gap(int)}
 * between a panel and the one above it in the same column, so
 * Graph sits the set gap under OpModes and Telemetry the same
 * gap under Config — Graph is <em>not</em> row-aligned with
 * Telemetry and there is no dead space under a short panel.
 * A panel spanning every column (Logcat, Gamepads) breaks the
 * columns and takes the full width below them. Rows only order
 * panels within their column.
 *
 * <p>Unless locked, browsers drag panels between/within
 * columns with magnet snapping to the target column and gap
 * slot (auto-scroll near viewport edges), and resize panels by
 * their right/bottom/corner handles — width and height, with
 * panel content scrolling internally when a set height is too
 * small. Arrangement and sizes persist per browser; the code
 * layout ({@link #place}, {@link #size(Page, int, int)},
 * {@link #gap(int)}) is the default and Reset returns to it.
 * Children added without {@link #place} flow row-major. On
 * narrow screens panels stack in placement order.
 */
public class PanelPageGroup extends PageGroup {

    /** Default gap (px) between panels: between columns, and
     *  between a panel and the one above it in its column. */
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
        private final int width;
        private final int height;

        Placement(String pageId, int row, int column,
                  int rowSpan, int columnSpan) {
            this(pageId, row, column, rowSpan, columnSpan, 0, 0);
        }

        Placement(String pageId, int row, int column,
                  int rowSpan, int columnSpan, int x, int y) {
            this(pageId, row, column, rowSpan, columnSpan, x, y, 0, 0);
        }

        Placement(String pageId, int row, int column,
                  int rowSpan, int columnSpan, int x, int y,
                  int width, int height) {
            this.pageId = pageId;
            this.row = row;
            this.column = column;
            this.rowSpan = rowSpan;
            this.columnSpan = columnSpan;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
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

        /** Code-default width (px), 0 = fill the column. */
        public int width() {
            return width;
        }

        /** Code-default height (px), 0 = fit content. */
        public int height() {
            return height;
        }
    }

    private final Map<String, Placement> placements =
            new LinkedHashMap<String, Placement>();
    private int columns = 2;
    private int gap = GAP_PX;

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
        ensureChild(child, true);
        synchronized (placements) {
            Placement old = placements.get(child.id());
            placements.put(child.id(), new Placement(
                    child.id(), row, column, rowSpan, columnSpan,
                    old == null ? 0 : old.x, old == null ? 0 : old.y,
                    old == null ? 0 : old.width,
                    old == null ? 0 : old.height));
        }
        return this;
    }

    /**
     * Registers {@code child} if new. A different instance
     * reusing an existing child's id is rejected instead of
     * silently moving/sizing the already-registered panel.
     */
    private void ensureChild(Page child, boolean direct) {
        Page existing = child(child.id());
        if (existing != null) {
            if (existing != child) {
                throw new IllegalArgumentException(
                        "a different page with id \"" + child.id()
                                + "\" is already in group \"" + id() + "\"");
            }
            return;
        }
        if (direct) {
            super.add(child);
        } else {
            add(child);
        }
    }

    /**
     * Legacy freeform x/y offset. Masonry layout positions
     * panels by column and gap, so offsets no longer move a
     * panel; kept so existing code compiles. Use
     * {@link #place} for column/order and {@link #size} for
     * dimensions. Fluent.
     */
    public PanelPageGroup offset(Page child, int x, int y) {
        if (child == null) {
            throw new IllegalArgumentException("null child page");
        }
        ensureChild(child, false);
        synchronized (placements) {
            Placement old = placements.get(child.id());
            placements.put(child.id(), new Placement(child.id(),
                    old.row, old.column, old.rowSpan, old.columnSpan,
                    x, y, old.width, old.height));
        }
        return this;
    }

    /**
     * Fixed gap (px) between columns and between a panel and
     * the one above it in its column. Default {@link #GAP_PX}.
     * Fluent.
     */
    public PanelPageGroup gap(int gapPx) {
        if (gapPx < 0) {
            throw new IllegalArgumentException("gap < 0");
        }
        this.gap = gapPx;
        return this;
    }

    public int gap() {
        return gap;
    }

    /**
     * Code-default panel size (px): width 0 fills the column,
     * height 0 fits content; a set height makes the panel
     * content scroll internally when it does not fit. Browsers
     * can resize by the panel handles unless locked; their
     * sizes persist per browser and Reset returns to this.
     * Fluent.
     */
    public PanelPageGroup size(Page child, int widthPx, int heightPx) {
        if (child == null) {
            throw new IllegalArgumentException("null child page");
        }
        if (widthPx < 0 || heightPx < 0) {
            throw new IllegalArgumentException(
                    "bad size " + widthPx + "x" + heightPx);
        }
        ensureChild(child, false);
        synchronized (placements) {
            Placement old = placements.get(child.id());
            placements.put(child.id(), new Placement(child.id(),
                    old.row, old.column, old.rowSpan, old.columnSpan,
                    old.x, old.y, widthPx, heightPx));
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
                // First genuinely free cell (spans included),
                // not placements.size() — explicitly placed
                // panels may leave holes or sit far out.
                java.util.Set<Long> occupied =
                        new java.util.HashSet<Long>();
                for (Placement placement : placements.values()) {
                    for (int r = placement.row;
                         r < placement.row + placement.rowSpan; r++) {
                        for (int c = placement.column;
                             c < placement.column
                                     + placement.columnSpan; c++) {
                            occupied.add(((long) r << 32) | c);
                        }
                    }
                }
                int index = 0;
                while (occupied.contains(
                        ((long) (index / columns) << 32)
                                | (index % columns))) {
                    index++;
                }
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
        return "\"gap\":" + gap + ",\"masonry\":true";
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
                + ",\"y\":" + placement.y
                + ",\"width\":" + placement.width
                + ",\"height\":" + placement.height;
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
