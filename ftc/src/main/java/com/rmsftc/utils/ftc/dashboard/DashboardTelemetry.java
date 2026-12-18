package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.ftc.utils.Hooks;

import org.firstinspires.ftc.robotcore.external.Func;
import org.firstinspires.ftc.robotcore.external.Telemetry;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Captures telemetry lines so the dashboard can show them in the browser,
 * alongside (not instead of) the Driver Station display.
 *
 * <p>Two ways to feed it:
 * <ul>
 *   <li>Directly: {@code dashboardTelemetry.addData("rpm", rpm); ... update();}</li>
 *   <li>By wrapping the OpMode's real telemetry:
 *       {@code telemetry = dashboardTelemetry.wrap(telemetry);} — every
 *       {@code addData}/{@code addLine}/{@code clear}/{@code update} call
 *       is captured here and forwarded to the real telemetry, so existing
 *       OpMode code needs no changes. {@link #inject(Telemetry)} does the
 *       wrap and installs the result on the active OpMode via
 *       {@link Hooks#injectCustomTelemetry(Telemetry)}.</li>
 * </ul>
 *
 * <p>{@code update()} snapshots the pending lines; {@link #lines()} and
 * {@link #toJson()} serve that snapshot (or the pending lines if
 * {@code update()} was never called). With auto-clear on (the default,
 * matching FTC telemetry), {@code update()} also clears the pending lines.
 *
 * <p>Retained items (see {@code Telemetry.Item#setRetained}) survive
 * {@code update()}'s auto-clear and {@link #clear()}, exactly as on the
 * Driver Station; {@link #clearAll()} drops them too. The wrapper
 * returns item/line handles that capture {@code setRetained} /
 * {@code setCaption} / {@code setValue} / chained {@code addData}, so
 * existing OpMode code keeps working unchanged — including against a
 * capture-only telemetry, where {@code addData} used to return null.
 *
 * <p>{@link #toJson()} shape:
 * <pre>{@code
 * {"data":{"rpm":3200,"mode":"AUTO"},"lines":["ready"],"seq":42,"time":1718000000000}
 * }</pre>
 * Numeric values stay numeric (so the UI can graph them, FTC
 * Dashboard / Pulse style); everything else is a string exactly as it
 * would read on the Driver Station. {@code seq}/{@code time} stamp the
 * last {@code update()} packet. All methods are thread-safe.
 */
public class DashboardTelemetry {

    private static final DashboardTelemetry SHARED = new DashboardTelemetry();

    private final Object lock = new Object();
    // Guarded by lock. Insertion order = display order.
    private final Map<String, String> pendingData = new LinkedHashMap<>();
    private final Map<String, Double> pendingNumeric = new LinkedHashMap<>();
    private final List<String> pendingLines = new ArrayList<>();
    private final Set<String> retained = new HashSet<>();
    private Map<String, String> snapshotData = new LinkedHashMap<>();
    private Map<String, Double> snapshotNumeric = new LinkedHashMap<>();
    private List<String> snapshotLines = new ArrayList<>();
    private boolean hasSnapshot = false;
    private boolean autoClear = true;
    private long updateSeq = 0;
    private long updateTimeMs = 0;
    private Telemetry.DisplayFormat displayFormat = Telemetry.DisplayFormat.CLASSIC;
    // Capture-only addAction runnables (with a real telemetry they are
    // forwarded and the real one runs them; running them here too
    // would double-fire).
    private final Map<Object, Runnable> actions = new LinkedHashMap<>();
    // True on a thread while it is inside update() (running actions or
    // forwarding to the real telemetry). An action that calls update()
    // again on the same thread is a no-op instead of recursing until
    // StackOverflowError: the outer update publishes after all actions
    // run, so data the action added is included in that frame.
    private final ThreadLocal<Boolean> updating = new ThreadLocal<>();

    /**
     * The shared instance used by the static {@link #inject(Telemetry)}.
     * {@link UtilDashboard#telemetry()} returns this same instance, so
     * telemetry captured via {@code inject} shows on the dashboard page —
     * and values published directly stay visible across dashboards and
     * OpModes until {@link #clearAll()} is called.
     */
    public static DashboardTelemetry shared() {
        return SHARED;
    }

    // ------------------------------------------------------------------
    // Direct capture
    // ------------------------------------------------------------------

    /** Records {@code caption: value}. Re-adding a caption replaces its value in place. */
    public DashboardTelemetry addData(String caption, Object value) {
        if (caption == null) return this;
        String text = value == null ? "" : value.toString();
        double numeric = value instanceof Number ? ((Number) value).doubleValue() : Double.NaN;
        synchronized (lock) {
            pendingData.put(caption, text);
            if (Double.isFinite(numeric)) {
                pendingNumeric.put(caption, numeric);
            } else {
                pendingNumeric.remove(caption);
            }
        }
        return this;
    }

    /**
     * Marks a caption retained (or not): retained values survive
     * {@code update()}'s auto-clear and {@link #clear()} until
     * {@link #clearAll()} or un-retaining, matching FTC telemetry.
     */
    public DashboardTelemetry setRetained(String caption, boolean isRetained) {
        if (caption == null) return this;
        synchronized (lock) {
            if (isRetained) retained.add(caption);
            else retained.remove(caption);
        }
        return this;
    }

    public boolean isRetained(String caption) {
        synchronized (lock) {
            return retained.contains(caption);
        }
    }

    /**
     * Alias for {@link #addData(String, Object)}, matching
     * {@code GraphRegistry.add(...)}. {@code addData} is the canonical
     * name (it matches FTC {@link Telemetry}); either way, call
     * {@link #update()} to publish a batch — once {@code update()} has
     * been called, later {@code addData} calls stay hidden until the
     * next {@code update()}.
     */
    public DashboardTelemetry add(String caption, Object value) {
        return addData(caption, value);
    }

    /** Records {@code caption: String.format(format, args)} (US locale, like FTC telemetry). */
    public DashboardTelemetry addData(String caption, String format, Object... args) {
        if (caption == null) return this;
        String text;
        try {
            text = String.format(Locale.US, format, args);
        } catch (RuntimeException e) {
            // A bad format string should not kill the OpMode loop; show it raw.
            text = format;
        }
        return addData(caption, text);
    }

    /** Records a caption-less line. */
    public DashboardTelemetry addLine(String line) {
        synchronized (lock) {
            pendingLines.add(line == null ? "" : line);
        }
        return this;
    }

    /** Records a blank line. */
    public DashboardTelemetry addLine() {
        return addLine("");
    }

    /** Drops pending data/lines except retained items (FTC {@code clear()} semantics). */
    public DashboardTelemetry clear() {
        synchronized (lock) {
            pendingData.keySet().retainAll(retained);
            pendingNumeric.keySet().retainAll(retained);
            pendingLines.clear();
        }
        return this;
    }

    /** Drops everything, retained items included. */
    public DashboardTelemetry clearAll() {
        synchronized (lock) {
            pendingData.clear();
            pendingNumeric.clear();
            pendingLines.clear();
            retained.clear();
            snapshotData = new LinkedHashMap<>();
            snapshotNumeric = new LinkedHashMap<>();
            snapshotLines = new ArrayList<>();
            hasSnapshot = false;
        }
        return this;
    }

    /** Removes one caption (pending and retained flag). */
    public boolean removeData(String caption) {
        synchronized (lock) {
            retained.remove(caption);
            pendingNumeric.remove(caption);
            return pendingData.remove(caption) != null;
        }
    }

    /**
     * Runs capture-only actions, then snapshots the pending lines for
     * {@link #lines()}/{@link #toJson()}. If auto-clear is on, the
     * pending lines are then cleared.
     *
     * <p>Re-entrant calls are safe: an action that calls
     * {@code update()} again (directly or through the wrapped
     * telemetry) does not recurse — the inner call returns true
     * immediately and the outer call publishes once, including data
     * the action added. An action that throws, including an
     * {@link Error}, neither stops the remaining actions nor prevents
     * the publish.
     *
     * @return true, mirroring {@link Telemetry#update()}
     */
    public boolean update() {
        if (Boolean.TRUE.equals(updating.get())) {
            return true;
        }
        updating.set(Boolean.TRUE);
        try {
            return updateGuarded();
        } finally {
            updating.remove();
        }
    }

    /** {@link #update()} body; caller holds the re-entrancy guard. */
    private boolean updateGuarded() {
        List<Runnable> toRun;
        synchronized (lock) {
            toRun = new ArrayList<>(actions.values());
        }
        for (Runnable action : toRun) {
            try {
                action.run();
            } catch (RuntimeException | Error ignored) {
                // A telemetry action must not kill the OpMode loop,
                // stop later actions, or prevent the publish below.
            }
        }
        publish();
        return true;
    }

    private void publish() {
        synchronized (lock) {
            snapshotData = new LinkedHashMap<>(pendingData);
            snapshotNumeric = new LinkedHashMap<>(pendingNumeric);
            snapshotLines = new ArrayList<>(pendingLines);
            hasSnapshot = true;
            updateSeq++;
            updateTimeMs = System.currentTimeMillis();
            if (autoClear) {
                pendingData.keySet().retainAll(retained);
                pendingNumeric.keySet().retainAll(retained);
                pendingLines.clear();
            }
        }
    }

    /** Packet sequence number of the last {@link #update()} (0 before the first). */
    public long updateSeq() {
        synchronized (lock) {
            return updateSeq;
        }
    }

    /** Wall-clock ms of the last {@link #update()} (0 before the first). */
    public long updateTimeMs() {
        synchronized (lock) {
            return updateTimeMs;
        }
    }

    /**
     * Numeric values from the last snapshot (caption -&gt; value), for
     * auto-graphing. Only values added as {@link Number}s appear;
     * formatted strings do not.
     */
    public Map<String, Double> numericValues() {
        synchronized (lock) {
            Map<String, Double> source = hasSnapshot ? snapshotNumeric : pendingNumeric;
            return Collections.unmodifiableMap(new LinkedHashMap<>(source));
        }
    }

    static final class NumericPacket {
        final long seq;
        final long timeMs;
        final Map<String, Double> values;

        NumericPacket(long seq, long timeMs, Map<String, Double> values) {
            this.seq = seq;
            this.timeMs = timeMs;
            this.values = Collections.unmodifiableMap(values);
        }
    }

    NumericPacket numericPacketAfter(long seq) {
        synchronized (lock) {
            // Published maps are replaced, not mutated.
            return hasSnapshot && updateSeq > seq
                    ? new NumericPacket(updateSeq, updateTimeMs, snapshotNumeric) : null;
        }
    }

    /** Display format set through the wrapper (HTML is recorded, not rendered raw). */
    public Telemetry.DisplayFormat displayFormat() {
        synchronized (lock) {
            return displayFormat;
        }
    }

    public void setDisplayFormat(Telemetry.DisplayFormat format) {
        synchronized (lock) {
            if (format != null) displayFormat = format;
        }
    }

    public boolean isAutoClear() {
        synchronized (lock) {
            return autoClear;
        }
    }

    public void setAutoClear(boolean autoClear) {
        synchronized (lock) {
            this.autoClear = autoClear;
        }
    }

    /**
     * Caption -&gt; value map from the last {@link #update()} snapshot, or
     * the pending data if {@code update()} was never called. A copy;
     * safe to iterate while robot code keeps writing.
     */
    public Map<String, String> lines() {
        synchronized (lock) {
            Map<String, String> source = hasSnapshot ? snapshotData : pendingData;
            return Collections.unmodifiableMap(new LinkedHashMap<>(source));
        }
    }

    /** Caption-less lines, same snapshot rules as {@link #lines()}. */
    public List<String> plainLines() {
        synchronized (lock) {
            List<String> source = hasSnapshot ? snapshotLines : pendingLines;
            return Collections.unmodifiableList(new ArrayList<>(source));
        }
    }

    /** Captured telemetry as JSON; see class docs for the shape. */
    public String toJson() {
        // One snapshot under one lock acquisition: data, numeric
        // values, plain lines, and seq/time must all describe the
        // same update packet, never a mix of two frames.
        Map<String, String> data;
        Map<String, Double> numeric;
        List<String> plain;
        long seq;
        long time;
        String format;
        synchronized (lock) {
            data = new LinkedHashMap<>(hasSnapshot ? snapshotData : pendingData);
            numeric = new LinkedHashMap<>(
                    hasSnapshot ? snapshotNumeric : pendingNumeric);
            plain = new ArrayList<>(hasSnapshot ? snapshotLines : pendingLines);
            seq = updateSeq;
            time = updateTimeMs;
            format = displayFormat.name();
        }
        StringBuilder sb = new StringBuilder("{\"data\":{");
        boolean first = true;
        for (Map.Entry<String, String> entry : data.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(Json.escape(entry.getKey())).append("\":");
            Double number = numeric.get(entry.getKey());
            if (number != null) {
                sb.append(ConfigRegistry.numberJson(number));
            } else {
                sb.append('"').append(Json.escape(entry.getValue())).append('"');
            }
        }
        sb.append("},\"lines\":[");
        for (int i = 0; i < plain.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(Json.escape(plain.get(i))).append('"');
        }
        sb.append("],\"seq\":").append(seq)
                .append(",\"time\":").append(time)
                .append(",\"format\":\"").append(format).append("\"}");
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Wrapping real telemetry
    // ------------------------------------------------------------------

    /**
     * Returns a {@link Telemetry} that captures {@code addData} /
     * {@code addLine} / {@code clear} / {@code clearAll} / {@code update}
     * into this instance and forwards every call to {@code real}.
     *
     * <p>{@code real} may be null, in which case calls are only captured;
     * {@code addData}/{@code addLine} still return working item/line
     * handles, so {@code .setRetained(...)} chaining is safe.
     *
     * <p>Re-wrapping is detected: wrapping a telemetry this instance
     * already wrapped returns it unchanged (so
     * {@code telemetry = inject(telemetry)} twice does not capture or
     * forward twice), and wrapping another capture's wrapper unwraps
     * to the underlying real telemetry first. The capture's auto-clear
     * is synced from {@code real} here, so a real telemetry with
     * auto-clear off does not have its lines cleared by the capture
     * (or vice versa).
     */
    public Telemetry wrap(Telemetry real) {
        CapturingHandler existing = capturingHandlerOf(real);
        if (existing != null) {
            if (existing.owner() == this) {
                return real;
            }
            real = existing.real;
        }
        if (real != null) {
            try {
                setAutoClear(real.isAutoClear());
            } catch (RuntimeException ignored) {
                // Keep the capture's current setting if the real
                // telemetry cannot answer.
            }
        }
        return (Telemetry) Proxy.newProxyInstance(
                DashboardTelemetry.class.getClassLoader(),
                new Class<?>[]{Telemetry.class},
                new CapturingHandler(real));
    }

    /** The capturing handler behind {@code telemetry}, or null if not one of ours. */
    private static CapturingHandler capturingHandlerOf(Telemetry telemetry) {
        if (telemetry != null && Proxy.isProxyClass(telemetry.getClass())) {
            InvocationHandler handler = Proxy.getInvocationHandler(telemetry);
            if (handler instanceof CapturingHandler) {
                return (CapturingHandler) handler;
            }
        }
        return null;
    }

    /** Capture-only telemetry: {@code wrap(null)}. */
    public Telemetry asTelemetry() {
        return wrap(null);
    }

    /**
     * Wraps {@code real} and installs the wrapper on the active user
     * OpMode via {@link Hooks#injectCustomTelemetry(Telemetry)}. If no
     * user OpMode is active, the wrapper is returned but not installed;
     * a warning is logged.
     *
     * @return the wrapped telemetry
     */
    public static Telemetry inject(DashboardTelemetry capture, Telemetry real) {
        Telemetry wrapped = capture.wrap(real);
        Hooks.injectCustomTelemetry(wrapped);
        return wrapped;
    }

    /**
     * Like {@link #inject(DashboardTelemetry, Telemetry)} but capturing
     * into {@link #shared()}, so the dashboard page can read it back.
     *
     * @return the wrapped telemetry that was injected
     */
    public static Telemetry inject(Telemetry real) {
        return inject(SHARED, real);
    }

    private class CapturingHandler implements InvocationHandler {
        private final Telemetry real;

        CapturingHandler(Telemetry real) {
            this.real = real;
        }

        DashboardTelemetry owner() {
            return DashboardTelemetry.this;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            switch (name) {
                case "addData": {
                    String caption = args != null && args.length > 0
                            ? (String) args[0] : null;
                    captureAddData(args);
                    Object realItem = real == null ? null : invokeReal(method, args);
                    return itemProxy(caption, realItem);
                }
                case "addLine": {
                    String text = args != null && args.length > 0
                            && args[0] != null ? (String) args[0] : "";
                    addLine(text);
                    Object realLine = real == null ? null : invokeReal(method, args);
                    return lineProxy(text, realLine);
                }
                case "removeItem": {
                    String caption = captionOf(args != null ? args[0] : null);
                    boolean removed = caption != null && removeData(caption);
                    if (real != null) {
                        Object result = invokeReal(method,
                                new Object[]{unwrap(args[0])});
                        return result != null ? result : removed;
                    }
                    return removed;
                }
                case "removeLine": {
                    String text = lineTextOf(args != null ? args[0] : null);
                    boolean removed = false;
                    if (text != null) {
                        synchronized (lock) {
                            removed = pendingLines.remove(text);
                        }
                    }
                    if (real != null) {
                        Object result = invokeReal(method,
                                new Object[]{unwrap(args[0])});
                        return result != null ? result : removed;
                    }
                    return removed;
                }
                case "addAction":
                    if (real == null && args != null && args[0] instanceof Runnable) {
                        Object token = new Object();
                        synchronized (lock) {
                            actions.put(token, (Runnable) args[0]);
                        }
                        return token;
                    }
                    break;
                case "removeAction":
                    if (real == null) {
                        synchronized (lock) {
                            return actions.remove(args != null ? args[0] : null) != null;
                        }
                    }
                    break;
                case "setDisplayFormat":
                    if (args != null && args[0] instanceof Telemetry.DisplayFormat) {
                        setDisplayFormat((Telemetry.DisplayFormat) args[0]);
                    }
                    break;
                case "clear":
                    clear();
                    break;
                case "clearAll":
                    clearAll();
                    break;
                case "update": {
                    // Re-entrant update from an action the real
                    // telemetry is running: no-op (see update()); the
                    // outer call publishes once it returns.
                    if (Boolean.TRUE.equals(updating.get())) return true;
                    updating.set(Boolean.TRUE);
                    try {
                        if (real == null) return updateGuarded();
                        // Forward first, snapshot only on success: if the
                        // real telemetry throws or declines (returns
                        // false), the dashboard must not publish a frame
                        // the Driver Station never showed, and the pending
                        // lines stay pending for the next update.
                        Object result = invokeReal(method, args);
                        if (Boolean.FALSE.equals(result)) return false;
                        publish();
                        return result != null ? result : true;
                    } finally {
                        updating.remove();
                    }
                }
                case "log":
                    // Capture-only telemetry has no real Log;
                    // hand back a no-op instead of null so
                    // telemetry.log().add(...) cannot NPE.
                    if (real == null) return logProxy();
                    break;
                case "setAutoClear":
                    setAutoClear((Boolean) args[0]);
                    break;
                case "isAutoClear": {
                    if (real == null) return isAutoClear();
                    Object result = invokeReal(method, args);
                    if (result instanceof Boolean) {
                        // Keep the capture in sync if auto-clear was
                        // changed on the real telemetry directly.
                        setAutoClear((Boolean) result);
                    }
                    return result;
                }
                case "toString":
                    return "DashboardTelemetry.wrap(" + real + ")";
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    break;
            }
            if (real != null) {
                try {
                    return method.invoke(real, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            }
            return defaultValue(method.getReturnType());
        }

        private Object invokeReal(Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(real, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        // Item/line handles are proxies so setRetained/setCaption/
        // setValue/chained addData are captured as well as forwarded.
        // The handler carries the caption/text + real handle for
        // removeItem/removeLine unwrapping.
        private Object itemProxy(String caption, Object realItem) {
            return Proxy.newProxyInstance(
                    DashboardTelemetry.class.getClassLoader(),
                    new Class<?>[]{Telemetry.Item.class},
                    new ItemHandler(caption, realItem, this));
        }

        private Object lineProxy(String text, Object realLine) {
            return Proxy.newProxyInstance(
                    DashboardTelemetry.class.getClassLoader(),
                    new Class<?>[]{Telemetry.Line.class},
                    new LineHandler(text, realLine, this));
        }

        private String captionOf(Object item) {
            if (item != null && Proxy.isProxyClass(item.getClass())) {
                InvocationHandler handler = Proxy.getInvocationHandler(item);
                if (handler instanceof ItemHandler) {
                    return ((ItemHandler) handler).caption;
                }
            }
            return null;
        }

        private String lineTextOf(Object line) {
            if (line != null && Proxy.isProxyClass(line.getClass())) {
                InvocationHandler handler = Proxy.getInvocationHandler(line);
                if (handler instanceof LineHandler) {
                    return ((LineHandler) handler).text;
                }
            }
            return null;
        }

        private Object unwrap(Object handle) {
            if (handle != null && Proxy.isProxyClass(handle.getClass())) {
                InvocationHandler handler = Proxy.getInvocationHandler(handle);
                if (handler instanceof ItemHandler) {
                    return ((ItemHandler) handler).realItem;
                }
                if (handler instanceof LineHandler) {
                    return ((LineHandler) handler).realLine;
                }
            }
            return handle;
        }

        private void captureAddData(Object[] args) {
            if (args == null || args.length < 2) return;
            String caption = (String) args[0];
            if (args.length == 2) {
                // addData(caption, value) or addData(caption, Func)
                addData(caption, evaluate(args[1]));
            } else if (args[2] instanceof Func) {
                // addData(caption, format, Func)
                addData(caption, (String) args[1], evaluate(args[2]));
            } else {
                // addData(caption, format, args...)
                addData(caption, (String) args[1], (Object[]) args[2]);
            }
        }

        private Object evaluate(Object value) {
            if (value instanceof Func) {
                try {
                    return ((Func<?>) value).value();
                } catch (RuntimeException e) {
                    return "<error: " + e.getMessage() + ">";
                }
            }
            return value;
        }

        private Object logProxy() {
            return Proxy.newProxyInstance(
                    DashboardTelemetry.class.getClassLoader(),
                    new Class<?>[]{Telemetry.Log.class},
                    (proxy, method, args) -> {
                        if ("toString".equals(method.getName())) {
                            return "DashboardTelemetry.Log(no-op)";
                        }
                        if ("hashCode".equals(method.getName())) {
                            return System.identityHashCode(proxy);
                        }
                        if ("equals".equals(method.getName())) {
                            return proxy == args[0];
                        }
                        return defaultValue(method.getReturnType());
                    });
        }

        private Object defaultValue(Class<?> returnType) {
            if (returnType == boolean.class) return false;
            if (returnType == int.class) return 0;
            if (returnType == long.class) return 0L;
            if (returnType == double.class) return 0.0;
            if (returnType == float.class) return 0f;
            if (returnType == String.class) return "";
            if (returnType.isEnum()) {
                Object[] constants = returnType.getEnumConstants();
                return constants.length == 0 ? null : constants[0];
            }
            return null;
        }
    }

    private class ItemHandler implements InvocationHandler {
        private volatile String caption;
        private final Object realItem;
        private final CapturingHandler owner;

        ItemHandler(String caption, Object realItem, CapturingHandler owner) {
            this.caption = caption;
            this.realItem = realItem;
            this.owner = owner;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            switch (method.getName()) {
                case "getCaption":
                    return caption;
                case "setCaption": {
                    String next = args != null ? (String) args[0] : null;
                    if (next == null) {
                        next = "";
                    }
                    synchronized (lock) {
                        if (caption != null && !caption.equals(next) && pendingData.containsKey(caption)) {
                            // Rebuild to keep display order under the new name.
                            Map<String, String> rebuilt = new LinkedHashMap<>();
                            for (Map.Entry<String, String> e : pendingData.entrySet()) {
                                if (e.getKey().equals(next)) continue;
                                rebuilt.put(e.getKey().equals(caption) ? next : e.getKey(),
                                        e.getValue());
                            }
                            pendingData.clear();
                            pendingData.putAll(rebuilt);
                            Double number = pendingNumeric.remove(caption);
                            pendingNumeric.remove(next);
                            if (number != null) {
                                pendingNumeric.put(next, number);
                            }
                            boolean wasRetained = retained.remove(caption);
                            retained.remove(next);
                            if (wasRetained) {
                                retained.add(next);
                            }
                        }
                        caption = next;
                    }
                    forward(method, args);
                    return proxy;
                }
                case "setValue":
                    if (args != null && args.length == 1) {
                        addData(caption, owner.evaluate(args[0]));
                    } else if (args != null && args.length == 2
                            && args[1] instanceof Func) {
                        addData(caption, (String) args[0], owner.evaluate(args[1]));
                    } else if (args != null && args.length == 2) {
                        addData(caption, (String) args[0], (Object[]) args[1]);
                    }
                    forward(method, args);
                    return proxy;
                case "setRetained": {
                    boolean value = args != null && Boolean.TRUE.equals(args[0]);
                    setRetained(caption, value);
                    forward(method, args);
                    return proxy;
                }
                case "isRetained":
                    return isRetained(caption);
                case "addData": {
                    String nextCaption = args != null && args.length > 0
                            ? (String) args[0] : null;
                    owner.captureAddData(args);
                    Object nextReal = forward(method, args);
                    return owner.itemProxy(nextCaption, nextReal);
                }
                case "toString":
                    return "DashboardTelemetry.Item(" + caption + ")";
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    Object result = forward(method, args);
                    return result != null ? result : owner.defaultValue(method.getReturnType());
            }
        }

        private Object forward(Method method, Object[] args) throws Throwable {
            if (realItem == null) return null;
            try {
                return method.invoke(realItem, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }

    private class LineHandler implements InvocationHandler {
        private final String text;
        private final Object realLine;
        private final CapturingHandler owner;

        LineHandler(String text, Object realLine, CapturingHandler owner) {
            this.text = text;
            this.realLine = realLine;
            this.owner = owner;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if ("addData".equals(method.getName())) {
                String caption = args != null && args.length > 0
                        ? (String) args[0] : null;
                owner.captureAddData(args);
                Object realItem = null;
                if (realLine != null) {
                    try {
                        realItem = method.invoke(realLine, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                }
                return owner.itemProxy(caption, realItem);
            }
            if ("toString".equals(method.getName())) {
                return "DashboardTelemetry.Line(" + text + ")";
            }
            if ("hashCode".equals(method.getName())) {
                return System.identityHashCode(proxy);
            }
            if ("equals".equals(method.getName())) {
                return proxy == args[0];
            }
            return owner.defaultValue(method.getReturnType());
        }
    }
}
