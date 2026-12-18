package com.rmsftc.utils.ftc.dashboard;

/**
 * A {@link PageGroup} placing children side by side with a
 * draggable divider between them — two things you watch
 * together (telemetry next to graph, OpModes next to logcat).
 *
 * <pre>{@code
 * dashboard.addPage(new SplitPageGroup("watch", "Watch",
 *         new TelemetryPage(), new GraphPage())
 *         .ratio(0.4)); // left panel gets 40% of the width
 * }</pre>
 *
 * <p>With more than two children they share the width equally
 * and each divider adjusts its two neighbours. Unless locked,
 * panels can be dragged by their titles to reorder and
 * dividers dragged to resize; both persist per browser. On
 * narrow screens the split stacks vertically.
 */
public class SplitPageGroup extends PageGroup {

    private double ratio = 0.5;

    public SplitPageGroup(String id, String title, Page... children) {
        super(id, title, children);
    }

    /**
     * Fraction of the width the first panel gets (0.1–0.9,
     * default 0.5). Fluent.
     */
    public SplitPageGroup ratio(double ratio) {
        if (!(ratio >= 0.1 && ratio <= 0.9)) {
            throw new IllegalArgumentException(
                    "ratio must be 0.1-0.9, got " + ratio);
        }
        this.ratio = ratio;
        return this;
    }

    /** The configured first-panel width fraction. */
    public double ratio() {
        return ratio;
    }

    @Override
    public String layoutType() {
        return "split";
    }

    @Override
    protected String layoutExtraJson() {
        return "\"ratio\":" + ratio;
    }

    @Override
    public SplitPageGroup add(Page child) {
        super.add(child);
        return this;
    }

    @Override
    public SplitPageGroup locked(boolean locked) {
        super.locked(locked);
        return this;
    }

    @Override
    public SplitPageGroup description(String description) {
        super.description(description);
        return this;
    }

    @Override
    public SplitPageGroup icon(String icon) {
        super.icon(icon);
        return this;
    }

    @Override
    public SplitPageGroup order(int order) {
        super.order(order);
        return this;
    }
}
