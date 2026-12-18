package com.rmsftc.utils.ftc.dashboard;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * A {@link PageGroup} of collapsible sections: each child is a
 * header that expands/collapses its panel — for long pages
 * where only some sections matter at a time.
 *
 * <pre>{@code
 * dashboard.addPage(new AccordionPageGroup("pit", "Pit",
 *         new OpModePage(), new ConfigPage(), new LogcatPage())
 *         .open("opmodes")
 *         .allowMultiple(false));
 * }</pre>
 *
 * <p>By default the first child starts open and several may be
 * open at once; {@link #allowMultiple(boolean) allowMultiple(false)}
 * makes opening one close the others. Unless locked, sections
 * can be dragged by their handles to reorder; order persists
 * per browser.
 */
public class AccordionPageGroup extends PageGroup {

    private final Set<String> openIds = new LinkedHashSet<String>();
    private boolean allowMultiple = true;

    public AccordionPageGroup(String id, String title, Page... children) {
        super(id, title, children);
    }

    /** Children that start expanded (default: the first). Fluent. */
    public AccordionPageGroup open(String... childIds) {
        openIds.clear();
        if (childIds != null) {
            openIds.addAll(Arrays.asList(childIds));
        }
        return this;
    }

    /** The configured starting-open child ids. */
    public Set<String> openIds() {
        return Collections.unmodifiableSet(openIds);
    }

    /** Whether several sections may be open at once (default true). */
    public AccordionPageGroup allowMultiple(boolean allowMultiple) {
        this.allowMultiple = allowMultiple;
        return this;
    }

    public boolean allowMultiple() {
        return allowMultiple;
    }

    @Override
    public String layoutType() {
        return "accordion";
    }

    @Override
    protected String layoutExtraJson() {
        StringBuilder open = new StringBuilder("\"open\":[");
        boolean first = true;
        for (String id : openIds) {
            if (!first) {
                open.append(',');
            }
            first = false;
            open.append(Json.quote(id));
        }
        return open.append("],\"allowMultiple\":")
                .append(allowMultiple).toString();
    }

    @Override
    public AccordionPageGroup add(Page child) {
        super.add(child);
        return this;
    }

    @Override
    public AccordionPageGroup locked(boolean locked) {
        super.locked(locked);
        return this;
    }

    @Override
    public AccordionPageGroup description(String description) {
        super.description(description);
        return this;
    }

    @Override
    public AccordionPageGroup icon(String icon) {
        super.icon(icon);
        return this;
    }

    @Override
    public AccordionPageGroup order(int order) {
        super.order(order);
        return this;
    }
}
