package com.rmsftc.utils.ftc.dashboard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A page made of child pages ("panels") shown together on one
 * screen, instead of each child getting its own sidebar entry
 * and URL. The DriverStation is the built-in example; robot code
 * can build its own groups with {@link SequentialPageGroup}
 * (children stacked vertically) or {@link PanelPageGroup}
 * (children placed in a grid).
 *
 * <pre>{@code
 * dashboard.addPage(new PanelPageGroup("pit", "Pit")
 *         .place(new OpModePage(), 0, 0)
 *         .place(new TelemetryPage(), 0, 1)
 *         .place(new LogcatPage(), 1, 0, 1, 2));
 * }</pre>
 *
 * <p>Children keep their own ids inside the group: their APIs
 * nest under the group ({@code /api/page/<group>/<child>/...}
 * behaves exactly like the child's standalone
 * {@code /api/page/<child>/...} routes), and WebSocket messages
 * address a child with a {@code "panel"} field
 * ({@code {"page":"pit","panel":"opmodes","action":"init"}}) or
 * by the child's own id when no standalone page has it
 * ({@code {"page":"opmodes",...}}). A message naming no child
 * goes to the {@code opmodes} child for
 * {@code init}/{@code start}/{@code stop} actions and to every
 * child otherwise. Children are attached/detached with the
 * group, so they see the same {@link DashboardContext} they
 * would standalone.
 *
 * <p>Layout: the code layout is the default. Unless the group
 * (or the whole dashboard, see {@link UtilDashboard#locked})
 * {@link #isLocked() is locked}, browsers can drag panels by
 * their title handle to rearrange them; the arrangement
 * persists in that browser's localStorage and a Reset button
 * restores the code layout. Locking is for pit/competition
 * displays that must not be rearranged by accident.
 */
public abstract class PageGroup extends Page {

    private final String id;
    private final String title;
    private String description = "";
    private String icon = "";
    private int order = 100;
    private volatile boolean locked;

    private final Map<String, Page> childrenById =
            new LinkedHashMap<String, Page>();

    protected PageGroup(String id, String title, Page... children) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("PageGroup needs an id");
        }
        this.id = id;
        this.title = title == null ? id : title;
        if (children != null) {
            for (Page child : children) {
                add(child);
            }
        }
    }

    @Override
    public final String id() {
        return id;
    }

    @Override
    public final String title() {
        return title;
    }

    @Override
    public String description() {
        return description;
    }

    /** Fluent description shown under the title. */
    public PageGroup description(String description) {
        this.description = description == null ? "" : description;
        return this;
    }

    @Override
    public String icon() {
        return icon;
    }

    /** Fluent sidebar icon glyph. */
    public PageGroup icon(String icon) {
        this.icon = icon == null ? "" : icon;
        return this;
    }

    @Override
    public int order() {
        return order;
    }

    /** Fluent sidebar sort key (lower first). */
    public PageGroup order(int order) {
        this.order = order;
        return this;
    }

    /**
     * Locks the layout: browsers cannot drag panels to rearrange
     * this group. The dashboard-wide
     * {@link UtilDashboard#locked(boolean)} locks every group.
     */
    public PageGroup locked(boolean locked) {
        this.locked = locked;
        return this;
    }

    /** True if drag-to-rearrange is disabled for this group. */
    public boolean isLocked() {
        return locked;
    }

    /**
     * Adds a child panel. Ids must be unique within the group.
     * If the group is already attached, the child attaches too.
     */
    public PageGroup add(Page child) {
        if (child == null || child.id() == null
                || !child.id().matches("[A-Za-z0-9][A-Za-z0-9_-]*")) {
            // Same URL-safe rule as top-level pages: a child id
            // with '/' etc. could never be routed to.
            throw new IllegalArgumentException(
                    "child page id must be URL-safe "
                            + "([A-Za-z0-9][A-Za-z0-9_-]*): " + child);
        }
        if (child == this
                || (child instanceof PageGroup
                        && ((PageGroup) child).containsGroup(this))) {
            throw new IllegalArgumentException(
                    "page group \"" + id + "\" cannot contain itself");
        }
        synchronized (childrenById) {
            // Check before putting: a rejected duplicate must
            // not evict the child already registered.
            if (childrenById.containsKey(child.id())) {
                throw new IllegalArgumentException(
                        "duplicate child id \"" + child.id()
                                + "\" in group \"" + id + "\"");
            }
            childrenById.put(child.id(), child);
        }
        if (hasContext()) {
            child.attach(context());
        }
        return this;
    }

    private boolean containsGroup(PageGroup target) {
        for (Page child : children()) {
            if (child == target
                    || (child instanceof PageGroup
                            && ((PageGroup) child)
                                    .containsGroup(target))) {
                return true;
            }
        }
        return false;
    }

    /** The children, in the order they were added. */
    public List<Page> children() {
        synchronized (childrenById) {
            return Collections.unmodifiableList(
                    new ArrayList<Page>(childrenById.values()));
        }
    }

    /** One child by id, or null. */
    public Page child(String childId) {
        synchronized (childrenById) {
            return childId == null ? null : childrenById.get(childId);
        }
    }

    /** True if {@code childId} names one of this group's children. */
    public boolean hasChild(String childId) {
        synchronized (childrenById) {
            return childId != null && childrenById.containsKey(childId);
        }
    }

    /** Alias of {@link #children()} (panels are child pages). */
    public List<Page> panels() {
        return children();
    }

    /** Alias of {@link #child(String)}. */
    public Page panel(String panelId) {
        return child(panelId);
    }

    /** Alias of {@link #hasChild(String)}. */
    public boolean hasPanel(String panelId) {
        return hasChild(panelId);
    }

    /** Layout kind for the web UI: {@code "sequential"} / {@code "panel"}. */
    public abstract String layoutType();

    /** Grid columns for panel layouts; 1 for sequential. */
    public int columns() {
        return 1;
    }

    /**
     * Extra per-child layout fields as a JSON object fragment
     * (e.g. {@code "\"row\":0,\"column\":1"}), or "" for none.
     * Panel groups override this with grid placement.
     */
    protected String childLayoutJson(Page child) {
        return "";
    }

    /**
     * Extra group-level layout fields as a JSON object fragment
     * (e.g. {@code "\"ratio\":0.5"}), or "" for none. Tab /
     * split / accordion groups override this with their options.
     */
    protected String layoutExtraJson() {
        return "";
    }

    /**
     * The group layout as JSON for the web UI:
     * {@code {"type":"panel","locked":false,"columns":2,
     * "children":[{"id":...,"title":...,"row":0,...}]}}.
     */
    public String layoutJson() {
        StringBuilder out = new StringBuilder();
        out.append("{\"type\":").append(Json.quote(layoutType()));
        out.append(",\"locked\":").append(locked);
        out.append(",\"columns\":").append(Math.max(1, columns()));
        String extra = layoutExtraJson();
        if (extra != null && !extra.isEmpty()) {
            out.append(',').append(extra);
        }
        out.append(",\"children\":[");
        boolean first = true;
        for (Page child : children()) {
            if (!first) {
                out.append(',');
            }
            first = false;
            out.append('{');
            out.append("\"id\":").append(Json.quote(child.id()));
            out.append(",\"title\":").append(Json.quote(
                    child.title() == null ? child.id() : child.title()));
            out.append(",\"description\":").append(Json.quote(
                    child.description() == null
                            ? "" : child.description()));
            out.append(",\"html\":").append(Json.quote(
                    child.html() == null ? "" : child.html()));
            String childExtra = childLayoutJson(child);
            if (childExtra != null && !childExtra.isEmpty()) {
                out.append(',').append(childExtra);
            }
            out.append('}');
        }
        return out.append("]}").toString();
    }

    /**
     * {@code {"id":...,"type":...,"locked":...,"children":[...],
     * "panels":[...]}} — {@code panels} mirrors {@code children}
     * for clients written against the old DriverStation shape.
     */
    public String dataJson() {
        String layout = layoutJson();
        String children = layout.substring(
                layout.indexOf("\"children\":") + "\"children\":".length(),
                layout.length() - 1);
        return "{\"id\":" + Json.quote(id)
                + ",\"title\":" + Json.quote(title)
                + ",\"type\":" + Json.quote(layoutType())
                + ",\"locked\":" + locked
                + ",\"columns\":" + Math.max(1, columns())
                + ",\"children\":" + children
                + ",\"panels\":" + children + "}";
    }

    /** Attaches every child to the same dashboard. */
    @Override
    public void onAttach() {
        DashboardContext context = context();
        if (context == null) {
            return;
        }
        for (Page child : children()) {
            child.attach(context);
        }
    }

    /** Detaches every child (releases logcat readers, etc.). */
    @Override
    public void onDetach() {
        for (Page child : children()) {
            try {
                child.detach();
            } catch (RuntimeException ignored) {
                // One child must not keep the rest attached.
            }
        }
    }

    @Override
    public Response onApi(Request request) {
        if (request == null) {
            return Response.notFound();
        }
        // Route on subPath: it is the same on the server's first
        // offer and its full-path retry, so a child handler never
        // sees the request under two different shapes.
        String sub = request.subPath == null ? "/" : request.subPath;
        String prefix = "/api/page/" + id;
        if (sub.equals(prefix)) {
            sub = "/";
        } else if (sub.startsWith(prefix + "/")) {
            sub = sub.substring(prefix.length());
        }
        while (sub.length() > 1 && sub.endsWith("/")) {
            sub = sub.substring(0, sub.length() - 1);
        }
        if ("/".equals(sub) || "/data".equals(sub)) {
            if (!"GET".equalsIgnoreCase(request.method())
                    && !"HEAD".equalsIgnoreCase(request.method())) {
                return Response.notFound();
            }
            return Response.json(dataJson());
        }
        int slash = sub.indexOf('/', 1);
        String childId = slash < 0 ? sub.substring(1)
                : sub.substring(1, slash);
        Page child = child(childId);
        if (child == null) {
            return Response.json(404, Json.obj()
                    .put("error", "no such panel: " + childId).build());
        }
        if (!child.hasContext() && hasContext()) {
            child.attach(context());
        }
        String childSubPath = slash < 0 ? "/" : sub.substring(slash);
        return child.onApi(new Request(request.method, childSubPath,
                request.fullPath, childSubPath, request.query,
                request.headers, request.body));
    }

    @Override
    public void onMessage(String message) {
        if (message == null || !hasContext()) {
            return;
        }
        String childId = null;
        String trimmed = message.trim();
        if (trimmed.startsWith("{")) {
            childId = Json.getString(trimmed, "panel", null);
            if (childId == null) {
                childId = Json.getString(trimmed, "child", null);
            }
            if (childId == null) {
                // Old addressing: {"page":"opmodes",...} routed
                // here because no standalone page has that id.
                String page = Json.getString(trimmed, "page", null);
                if (page != null && hasChild(page)) {
                    childId = page;
                }
            }
            if (childId == null) {
                String action = Json.getString(trimmed, "action", null);
                if (action != null) {
                    String lower = action.toLowerCase(Locale.ROOT);
                    if (("init".equals(lower) || "start".equals(lower)
                            || "stop".equals(lower))
                            && hasChild("opmodes")) {
                        childId = "opmodes";
                    }
                }
            }
        }
        if (childId != null) {
            Page child = child(childId);
            if (child != null) {
                if (!child.hasContext()) {
                    child.attach(context());
                }
                child.onMessage(message);
            }
            return;
        }
        // No child named: offer to every child, as a broadcast
        // message used to reach every standalone page.
        for (Page child : children()) {
            try {
                if (!child.hasContext()) {
                    child.attach(context());
                }
                child.onMessage(message);
            } catch (RuntimeException ignored) {
                // One child must not break delivery to the rest.
            }
        }
    }
}
