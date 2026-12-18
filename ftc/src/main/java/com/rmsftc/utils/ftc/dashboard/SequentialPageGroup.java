package com.rmsftc.utils.ftc.dashboard;

/**
 * A {@link PageGroup} whose children stack vertically in the
 * order they were added — the original DriverStation layout.
 * Browsers can drag panels to reorder them unless locked
 * (see {@link PageGroup}).
 *
 * <pre>{@code
 * dashboard.addPage(new SequentialPageGroup("pit", "Pit",
 *         new TelemetryPage(), new LogcatPage()));
 * }</pre>
 */
public class SequentialPageGroup extends PageGroup {

    public SequentialPageGroup(String id, String title, Page... children) {
        super(id, title, children);
    }

    @Override
    public String layoutType() {
        return "sequential";
    }

    @Override
    public SequentialPageGroup add(Page child) {
        super.add(child);
        return this;
    }

    @Override
    public SequentialPageGroup locked(boolean locked) {
        super.locked(locked);
        return this;
    }

    @Override
    public SequentialPageGroup description(String description) {
        super.description(description);
        return this;
    }

    @Override
    public SequentialPageGroup icon(String icon) {
        super.icon(icon);
        return this;
    }

    @Override
    public SequentialPageGroup order(int order) {
        super.order(order);
        return this;
    }
}
