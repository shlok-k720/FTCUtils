package com.rmsftc.utils.ftc.dashboard;

import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;
import com.rmsftc.utils.ftc.utils.Hooks;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * {@link OpModeControl} backed by the robot's {@link OpModeManagerImpl},
 * reached through {@link Hooks#getOpModeManager()}.
 *
 * <p>The manager is looked up on every call rather than cached, because
 * the event loop (and its manager) is recreated when the Robot Controller
 * app restarts. Before the event loop exists every method degrades
 * gracefully: {@link #state()} is {@code "unavailable"}, the name list is
 * empty, and init/start/stop return false.
 *
 * <p>The OpMode name list comes from {@code RegisteredOpModes}
 * (RobotCore-internal, so reached by reflection to avoid a hard
 * dependency on its exact shape): {@code getInstance().getOpModes()}
 * yields metadata objects whose public {@code name} field is read. The
 * default stop OpMode ({@code $Stop$Robot$}) and system OpModes are
 * filtered out; flavor/group/description ride along for grouped
 * display. The list is cached for {@value #LIST_CACHE_MS} ms because
 * the dashboard ticker asks for state several times a second and the
 * reflection scan is not free. If that
 * reflection fails for any reason, the list falls back to just the active
 * OpMode name (if any). Note the list may include system/Blocks/OnBotJava
 * OpModes registered alongside the team's own.
 */
public class FtcOpModeControl implements OpModeControl {

    static final long LIST_CACHE_MS = 2000;

    private final Supplier<OpModeManagerImpl> managerSupplier;
    private volatile List<OpModeInfo> cachedInfos;
    private volatile long cachedAtMs;

    /** Uses {@link Hooks#getOpModeManager()} for the manager. */
    public FtcOpModeControl() {
        this(Hooks::getOpModeManager);
    }

    /** For tests / alternate wiring: supplies the manager (may return null). */
    public FtcOpModeControl(Supplier<OpModeManagerImpl> managerSupplier) {
        this.managerSupplier = Objects.requireNonNull(managerSupplier, "managerSupplier");
    }

    private OpModeManagerImpl manager() {
        try {
            return managerSupplier.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public List<String> opModeNames() {
        List<String> names = new ArrayList<>();
        for (OpModeInfo info : opModeInfos()) {
            names.add(info.name);
        }
        return Collections.unmodifiableList(names);
    }

    @Override
    public List<OpModeInfo> opModeInfos() {
        long now = System.currentTimeMillis();
        List<OpModeInfo> cached = cachedInfos;
        if (cached != null && now - cachedAtMs < LIST_CACHE_MS) {
            return cached;
        }
        List<OpModeInfo> infos = registeredOpModes();
        if (infos == null) {
            // Reflection path unavailable: at least offer the active one.
            infos = new ArrayList<>();
            String active = activeName();
            if (active != null && !OpModeManagerImpl.DEFAULT_OP_MODE_NAME.equals(active)) {
                infos.add(new OpModeInfo(active, "", "", ""));
            }
        }
        Collections.sort(infos, (a, b) -> {
            int byType = a.type.compareTo(b.type);
            if (byType != 0) return byType;
            int byGroup = String.CASE_INSENSITIVE_ORDER.compare(a.group, b.group);
            return byGroup != 0 ? byGroup
                    : String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name);
        });
        List<OpModeInfo> result = Collections.unmodifiableList(infos);
        cachedInfos = result;
        cachedAtMs = now;
        return result;
    }

    /**
     * OpModes from RegisteredOpModes via reflection, or null if that
     * internal API is not reachable in this RobotCore version.
     */
    private List<OpModeInfo> registeredOpModes() {
        try {
            Class<?> registered = Class.forName(
                    "org.firstinspires.ftc.robotcore.internal.opmode.RegisteredOpModes");
            Object instance = registered.getMethod("getInstance").invoke(null);
            if (instance == null) return null;
            Method getOpModes = registered.getMethod("getOpModes");
            Object metas = getOpModes.invoke(instance);
            if (!(metas instanceof Iterable)) return null;
            Set<String> seen = new LinkedHashSet<>();
            List<OpModeInfo> infos = new ArrayList<>();
            for (Object meta : (Iterable<?>) metas) {
                if (meta == null) continue;
                Object name = meta.getClass().getField("name").get(meta);
                if (!(name instanceof String) || ((String) name).isEmpty()
                        || OpModeManagerImpl.DEFAULT_OP_MODE_NAME.equals(name)
                        || !seen.add((String) name)) {
                    continue;
                }
                String flavor = enumField(meta, "flavor");
                if ("SYSTEM".equals(flavor)) {
                    continue;
                }
                infos.add(new OpModeInfo((String) name,
                        stringField(meta, "group"),
                        flavor == null ? "" : flavor.toLowerCase(Locale.ROOT),
                        stringField(meta, "description")));
            }
            return infos;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static String stringField(Object meta, String field) {
        try {
            Object value = meta.getClass().getField(field).get(meta);
            return value instanceof String ? (String) value : "";
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "";
        }
    }

    private static String enumField(Object meta, String field) {
        try {
            Object value = meta.getClass().getField(field).get(meta);
            return value instanceof Enum ? ((Enum<?>) value).name() : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    @Override
    public String activeName() {
        OpModeManagerImpl manager = manager();
        return activeName(manager);
    }

    private String activeName(OpModeManagerImpl manager) {
        if (manager == null) return null;
        try {
            return manager.getActiveOpModeName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public String state() {
        OpModeManagerImpl manager = manager();
        return state(manager);
    }

    private String state(OpModeManagerImpl manager) {
        if (manager == null) return "unavailable";
        String active = activeName(manager);
        if (active == null || OpModeManagerImpl.DEFAULT_OP_MODE_NAME.equals(active)) {
            return "stopped";
        }
        // opModeState is protected on OpModeManagerImpl: INIT while
        // waiting for start, LOOPING once started.
        try {
            Field stateField = OpModeManagerImpl.class.getDeclaredField("opModeState");
            stateField.setAccessible(true);
            Object state = stateField.get(manager);
            if (state != null) {
                String name = ((Enum<?>) state).name();
                if ("INIT".equals(name)) return "init";
                if ("LOOPING".equals(name)) return "running";
                return name.toLowerCase(Locale.ROOT);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // Fall through to the coarse answer below.
        }
        return "unknown";
    }

    @Override
    public boolean init(String name) {
        if (name == null || name.isEmpty()) return false;
        OpModeManagerImpl manager = manager();
        if (manager == null) return false;
        // Refuse names the robot does not have (when the list is known)
        // instead of reporting success for an init that goes nowhere.
        List<OpModeInfo> infos = opModeInfos();
        if (!infos.isEmpty() && !containsName(infos, name)) {
            // The list is cached; an OpMode registered since may be missing.
            cachedInfos = null;
            infos = opModeInfos();
            if (!infos.isEmpty() && !containsName(infos, name)) return false;
        }
        try {
            manager.initOpMode(name);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean containsName(List<OpModeInfo> infos, String name) {
        for (OpModeInfo info : infos) {
            if (info.name.equals(name)) return true;
        }
        return false;
    }

    @Override
    public boolean start() {
        OpModeManagerImpl manager = manager();
        if (manager == null) return false;
        // Nothing init'ed: starting the default stop OpMode is a no-op
        // the UI should not report as "Started".
        String active = activeName(manager);
        if (active == null
                || OpModeManagerImpl.DEFAULT_OP_MODE_NAME.equals(active)) {
            return false;
        }
        try {
            manager.startActiveOpMode();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean stop() {
        OpModeManagerImpl manager = manager();
        if (manager == null) return false;
        if ("stopped".equals(state(manager))) return false;
        try {
            manager.stopActiveOpMode();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
