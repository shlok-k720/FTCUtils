package com.rmsftc.utils.ftc.dashboard;

/**
 * A {@link PageGroup} showing one child at a time behind a tab
 * bar — for panels you switch between rather than watch all at
 * once (vision tuning, characterization, notes).
 *
 * <pre>{@code
 * dashboard.addPage(new TabPageGroup("tuning", "Tuning",
 *         new TelemetryPage(), new GraphPage(), new LogcatPage())
 *         .activeTab("graph"));
 * }</pre>
 *
 * <p>Unless locked, tabs can be dragged to reorder them; the
 * order and the selected tab persist per browser.
 */
public class TabPageGroup extends PageGroup {

    private String activeTab;

    public TabPageGroup(String id, String title, Page... children) {
        super(id, title, children);
    }

    /** Which child starts selected (default: the first). Fluent. */
    public TabPageGroup activeTab(String childId) {
        this.activeTab = childId;
        return this;
    }

    /** The configured starting tab, or null for the first child. */
    public String activeTab() {
        return activeTab;
    }

    @Override
    public String layoutType() {
        return "tab";
    }

    @Override
    protected String layoutExtraJson() {
        return activeTab == null ? ""
                : "\"activeTab\":" + Json.quote(activeTab);
    }

    @Override
    public TabPageGroup add(Page child) {
        super.add(child);
        return this;
    }

    @Override
    public TabPageGroup locked(boolean locked) {
        super.locked(locked);
        return this;
    }

    @Override
    public TabPageGroup description(String description) {
        super.description(description);
        return this;
    }

    @Override
    public TabPageGroup icon(String icon) {
        super.icon(icon);
        return this;
    }

    @Override
    public TabPageGroup order(int order) {
        super.order(order);
        return this;
    }
}
