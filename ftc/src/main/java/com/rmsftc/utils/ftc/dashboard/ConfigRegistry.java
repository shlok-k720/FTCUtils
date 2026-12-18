package com.rmsftc.utils.ftc.dashboard;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import com.rmsftc.utils.logger.Logger;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Registry of dashboard-editable config values.
 *
 * <p>Values get in two ways:
 * <ul>
 *   <li>Explicit registration, e.g.
 *       {@code registerDouble("Shooter", "targetRpm", () -> rpm, v -> rpm = v)}.</li>
 *   <li>Scanning fields annotated with {@link DashboardConfig}:
 *       {@link #scan(Class[])} for static fields,
 *       {@link #scanInstance(Object)} for instance fields.</li>
 * </ul>
 *
 * <p>Array fields (of a supported scalar type) edit as a JSON array
 * ({@code [1, 2, 3]}); nested-object fields (a PID-coefficients holder,
 * FTC Dashboard style) flatten recursively into their own group named
 * after the field, up to two levels deep. Reads and writes resolve the
 * current holder; a null holder is reported as unavailable.
 *
 * <p>Registering the same group + name again replaces the old entry, so
 * re-scanning a class is safe. All methods are thread-safe; user
 * suppliers/setters are never called while holding the registry lock.
 * No checked exceptions anywhere, so Kotlin callers need no try/catch.
 *
 * <p><b>Threading:</b> getters/setters run on dashboard server threads,
 * not the OpMode loop thread. Back them with {@code volatile} fields (or
 * atomics) so edits are reliably visible to the loop. <b>Persistence:</b>
 * edits are in memory only — restarting the app or creating a new
 * dashboard restores the values in your code, so copy tuned numbers back
 * into code yourself (same as FTC Dashboard config).
 *
 * <p>{@link #toJson()} shape (grouped, registration order preserved):
 * <pre>{@code
 * {"groups":{"Shooter":[
 *   {"name":"targetRpm","type":"double","value":3200,"min":0,"max":6000},
 *   {"name":"mode","type":"enum","enumType":"Mode","value":"AUTO",
 *    "options":["AUTO","TELEOP"]}
 * ]}}
 * }</pre>
 * {@code min}/{@code max} are omitted when unbounded. Non-finite numbers
 * (NaN/Infinity) are emitted as quoted strings so the JSON stays valid.
 */
public class ConfigRegistry {

    /** One registered config value. */
    public static final class Entry {
        private final String group;
        private final String name;
        private final Class<?> type;
        private final Supplier<Object> getter;
        private final Consumer<Object> setter;
        private final double min;
        private final double max;

        Entry(String group, String name, Class<?> type,
              Supplier<Object> getter, Consumer<Object> setter,
              double min, double max) {
            this.group = group;
            this.name = name;
            this.type = type;
            this.getter = getter;
            this.setter = setter;
            this.min = min;
            this.max = max;
        }

        public String group() {
            return group;
        }

        public String name() {
            return name;
        }

        /** Declared value type (primitive types stay primitive, e.g. {@code double.class}). */
        public Class<?> type() {
            return type;
        }

        /** Lower bound, or {@link Double#NaN} when unbounded. */
        public double min() {
            return min;
        }

        /** Upper bound, or {@link Double#NaN} when unbounded. */
        public double max() {
            return max;
        }

        /** Current value, boxed for primitives. May be null for reference types. */
        public Object get() {
            return getter.get();
        }

        /** Writes a value that is already of (or convertible to) {@link #type()}. */
        public void set(Object value) {
            setter.accept(convertValue(value, type, min, max));
        }

        /**
         * Parses {@code raw} (as sent by the dashboard page) into
         * {@link #type()}, clamps numbers to min/max, and writes it.
         *
         * @throws IllegalArgumentException if {@code raw} cannot be parsed
         */
        public void setFromString(String raw) {
            setter.accept(convert(raw, type, min, max));
        }

        /** JSON object for this entry, as it appears inside {@link ConfigRegistry#toJson()}. */
        public String toJson() {
            StringBuilder sb = new StringBuilder();
            sb.append("{\"name\":\"").append(Json.escape(name)).append('"');
            sb.append(",\"type\":\"").append(typeName(type)).append('"');
            if (type.isEnum()) {
                sb.append(",\"enumType\":\"").append(Json.escape(type.getSimpleName())).append('"');
            }
            String valueError = null;
            String value;
            try {
                value = valueJson(get());
            } catch (RuntimeException e) {
                // One broken getter must not take down the whole
                // config payload (or every other entry with it).
                value = "null";
                valueError = e.getMessage() == null
                        ? e.getClass().getSimpleName() : e.getMessage();
            }
            sb.append(",\"value\":").append(value);
            if (valueError != null) {
                sb.append(",\"error\":\"").append(Json.escape(valueError)).append('"');
            }
            if (!Double.isNaN(min)) {
                sb.append(",\"min\":").append(numberJson(min));
            }
            if (!Double.isNaN(max)) {
                sb.append(",\"max\":").append(numberJson(max));
            }
            if (type.isEnum()) {
                sb.append(",\"options\":[");
                Object[] constants = type.getEnumConstants();
                for (int i = 0; i < constants.length; i++) {
                    if (i > 0) sb.append(',');
                    sb.append('"').append(Json.escape(((Enum<?>) constants[i]).name())).append('"');
                }
                sb.append(']');
            } else if (type == boolean.class || type == Boolean.class) {
                sb.append(",\"options\":[\"true\",\"false\"]");
            }
            sb.append('}');
            return sb.toString();
        }
    }

    private final Object lock = new Object();
    // Key: length-prefixed group followed by name. Guarded by lock.
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    // ------------------------------------------------------------------
    // Explicit registration
    // ------------------------------------------------------------------

    /**
     * Registers one value. A null/empty {@code group} becomes "Config".
     * Re-registering the same group + name replaces the previous entry.
     *
     * @return this registry, for chaining
     */
    public ConfigRegistry register(String group, String name,
                                   Supplier<Object> getter, Consumer<Object> setter,
                                   Class<?> type) {
        return register(group, name, getter, setter, type, Double.NaN, Double.NaN);
    }

    /** Like {@link #register(String, String, Supplier, Consumer, Class)} with numeric bounds. */
    public ConfigRegistry register(String group, String name,
                                   Supplier<Object> getter, Consumer<Object> setter,
                                   Class<?> type, double min, double max) {
        Objects.requireNonNull(getter, "getter");
        Objects.requireNonNull(setter, "setter");
        Objects.requireNonNull(type, "type");
        String g = (group == null || group.isEmpty()) ? "Config" : group;
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("config name must not be empty");
        }
        if (!isSupportedType(type)) {
            throw new IllegalArgumentException(
                    "unsupported config type " + type.getName()
                            + " for \"" + name + "\" (supported: numeric"
                            + " primitives, boolean, char, String, enums,"
                            + " and arrays of those)");
        }
        double lo = normalizeMin(min);
        double hi = normalizeMax(max);
        if (!Double.isNaN(lo) && !Double.isNaN(hi) && lo > hi) {
            throw new IllegalArgumentException(
                    "config \"" + name + "\" has min " + min
                            + " greater than max " + max);
        }
        validateBoundsHaveValue(type, lo, hi, name);
        Entry entry = new Entry(g, name, type, getter, setter, lo, hi);
        synchronized (lock) {
            entries.put(key(g, name), entry);
        }
        return this;
    }

    public ConfigRegistry registerDouble(String group, String name,
                                         Supplier<Double> getter, Consumer<Double> setter) {
        return registerDouble(group, name, getter, setter, Double.NaN, Double.NaN);
    }

    public ConfigRegistry registerDouble(String group, String name,
                                         Supplier<Double> getter, Consumer<Double> setter,
                                         double min, double max) {
        Objects.requireNonNull(getter, "getter");
        Objects.requireNonNull(setter, "setter");
        return register(group, name,
                () -> getter.get(),
                value -> setter.accept(((Number) value).doubleValue()),
                double.class, min, max);
    }

    public ConfigRegistry registerInt(String group, String name,
                                      Supplier<Integer> getter, Consumer<Integer> setter) {
        return registerInt(group, name, getter, setter, Double.NaN, Double.NaN);
    }

    public ConfigRegistry registerInt(String group, String name,
                                      Supplier<Integer> getter, Consumer<Integer> setter,
                                      double min, double max) {
        Objects.requireNonNull(getter, "getter");
        Objects.requireNonNull(setter, "setter");
        return register(group, name,
                () -> getter.get(),
                value -> setter.accept(((Number) value).intValue()),
                int.class, min, max);
    }

    public ConfigRegistry registerBoolean(String group, String name,
                                          Supplier<Boolean> getter, Consumer<Boolean> setter) {
        Objects.requireNonNull(getter, "getter");
        Objects.requireNonNull(setter, "setter");
        return register(group, name,
                () -> getter.get(),
                value -> setter.accept((Boolean) value),
                boolean.class);
    }

    public ConfigRegistry registerString(String group, String name,
                                         Supplier<String> getter, Consumer<String> setter) {
        Objects.requireNonNull(getter, "getter");
        Objects.requireNonNull(setter, "setter");
        return register(group, name,
                () -> getter.get(),
                value -> setter.accept(value == null ? null : value.toString()),
                String.class);
    }

    /**
     * Registers an enum value (shown as a dropdown of its constants).
     * The explicit-registration counterpart of annotating an enum field
     * with {@link DashboardConfig}.
     */
    public <E extends Enum<E>> ConfigRegistry registerEnum(
            String group, String name,
            Supplier<E> getter, Consumer<E> setter, Class<E> type) {
        Objects.requireNonNull(getter, "getter");
        Objects.requireNonNull(setter, "setter");
        Objects.requireNonNull(type, "type");
        return register(group, name,
                () -> getter.get(),
                value -> setter.accept(type.cast(value)),
                type);
    }

    // Name-only forms: group defaults to "Config", for values that do
    // not need grouping. Argument order is (name, getter, setter) —
    // note the grouped forms above are (group, name, getter, setter).

    /** {@link #registerDouble(String, String, Supplier, Consumer)} in the default "Config" group. */
    public ConfigRegistry registerDouble(String name,
                                         Supplier<Double> getter, Consumer<Double> setter) {
        return registerDouble(null, name, getter, setter);
    }

    /** {@link #registerInt(String, String, Supplier, Consumer)} in the default "Config" group. */
    public ConfigRegistry registerInt(String name,
                                      Supplier<Integer> getter, Consumer<Integer> setter) {
        return registerInt(null, name, getter, setter);
    }

    /** {@link #registerBoolean(String, String, Supplier, Consumer)} in the default "Config" group. */
    public ConfigRegistry registerBoolean(String name,
                                          Supplier<Boolean> getter, Consumer<Boolean> setter) {
        return registerBoolean(null, name, getter, setter);
    }

    /** {@link #registerString(String, String, Supplier, Consumer)} in the default "Config" group. */
    public ConfigRegistry registerString(String name,
                                         Supplier<String> getter, Consumer<String> setter) {
        return registerString(null, name, getter, setter);
    }

    /** {@link #registerEnum(String, String, Supplier, Consumer, Class)} in the default "Config" group. */
    public <E extends Enum<E>> ConfigRegistry registerEnum(
            String name, Supplier<E> getter, Consumer<E> setter, Class<E> type) {
        return registerEnum(null, name, getter, setter, type);
    }

    // ------------------------------------------------------------------
    // Annotation scanning
    // ------------------------------------------------------------------

    /**
     * Registers every {@code static} field annotated with
     * {@link DashboardConfig} on the given classes (including inherited
     * fields). Instance fields are <em>not</em> registered here — use
     * {@link #scanInstance(Object)} for those; scanning a class whose
     * annotated fields are all instance fields registers nothing, so
     * check {@link #size()} if values do not appear. {@code final}
     * fields and unsupported types are skipped with a log warning.
     *
     * @return this registry, for chaining
     */
    public ConfigRegistry scan(Class<?>... classes) {
        if (classes == null) return this;
        for (Class<?> clazz : classes) {
            if (clazz == null) continue;
            // Most-derived field wins: a subclass field shadows a
            // same-named superclass field, so the superclass one must
            // not be registered over it.
            Set<String> seen = new HashSet<>();
            for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (!Modifier.isStatic(field.getModifiers())) continue;
                    if (!seen.add(field.getName())) continue;
                    registerFieldIsolated(field, null);
                }
            }
        }
        return this;
    }

    /**
     * Registers every non-static field annotated with
     * {@link DashboardConfig} on {@code instance} (including inherited
     * fields). Static annotated fields are left to {@link #scan(Class[])};
     * a class with both kinds needs both calls. {@code final} fields and
     * unsupported types are skipped with a log warning.
     *
     * @return this registry, for chaining
     */
    public ConfigRegistry scanInstance(Object instance) {
        Objects.requireNonNull(instance, "instance");
        Set<String> seen = new HashSet<>();
        for (Class<?> c = instance.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                if (!seen.add(field.getName())) continue;
                registerFieldIsolated(field, instance);
            }
        }
        return this;
    }

    /**
     * One bad field (inaccessible, invalid bounds, unresolvable type)
     * is skipped with a warning; it never aborts the rest of the scan.
     */
    private void registerFieldIsolated(Field field, Object owner) {
        try {
            registerField(field, owner);
        } catch (RuntimeException | LinkageError e) {
            Logger.warn("UtilDashboard config",
                    "skipping @DashboardConfig field " + field + ": " + e);
        }
    }

    private void registerField(Field field, Object owner) {
        DashboardConfig annotation = field.getAnnotation(DashboardConfig.class);
        if (annotation == null || field.isSynthetic()) return;
        if (Modifier.isFinal(field.getModifiers())) {
            Logger.warn("UtilDashboard config",
                    "skipping @DashboardConfig final field " + field
                            + " (the dashboard could not write it back;"
                            + " remove final to make it editable)");
            return;
        }
        field.setAccessible(true);
        String name = annotation.value().isEmpty() ? field.getName() : annotation.value();
        if (!registerFieldAs(field, () -> owner, annotation.group(), name,
                annotation.min(), annotation.max(), 0)) {
            Logger.warn("UtilDashboard config",
                    "skipping @DashboardConfig field " + field
                            + ": unsupported type " + field.getType().getName()
                            + " (supported: numeric primitives, boolean,"
                            + " char, String, enums, arrays of those, and"
                            + " nested holder objects)");
        }
    }

    /**
     * Registers one field, flattening nested holder objects (a
     * PID-coefficients holder, FTC Dashboard style) into a group named
     * after the field, up to two levels deep.
     *
     * @return false when the type is not editable at all
     */
    private boolean registerFieldAs(Field field, Supplier<Object> owner, String group,
                                    String name, double min, double max,
                                    int depth) {
        Class<?> type = field.getType();
        if (!isSupportedType(type)) {
            if (depth >= 2 || type.isPrimitive() || type.isArray()) {
                return false;
            }
            Supplier<Object> holder = () -> {
                Object value = readField(field, owner.get());
                if (value == null) {
                    throw new IllegalStateException("config holder is null: " + field.getName());
                }
                return value;
            };
            String nestedGroup = "Config".equals(group) ? name : group + " / " + name;
            boolean any = false;
            Set<String> seen = new HashSet<>();
            for (Class<?> c = type; c != null && c != Object.class;
                 c = c.getSuperclass()) {
                for (Field sub : c.getDeclaredFields()) {
                    if (sub.isSynthetic()
                            || Modifier.isStatic(sub.getModifiers())
                            || Modifier.isFinal(sub.getModifiers())) {
                        continue;
                    }
                    if (!seen.add(sub.getName())) continue;
                    try {
                        sub.setAccessible(true);
                        DashboardConfig subAnnotation =
                                sub.getAnnotation(DashboardConfig.class);
                        any |= registerFieldAs(sub, holder, nestedGroup,
                                sub.getName(),
                                subAnnotation != null ? subAnnotation.min() : min,
                                subAnnotation != null ? subAnnotation.max() : max,
                                depth + 1);
                    } catch (RuntimeException | LinkageError e) {
                        Logger.warn("UtilDashboard config",
                                "skipping nested config field " + sub + ": " + e);
                    }
                }
            }
            return any;
        }
        register(group, name,
                () -> readField(field, owner.get()),
                value -> {
                    try {
                        field.set(owner.get(), value);
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException("cannot write config field " + field, e);
                    }
                },
                type, min, max);
        return true;
    }

    private static Object readField(Field field, Object owner) {
        try {
            return field.get(owner);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("cannot read config field " + field, e);
        }
    }

    // ------------------------------------------------------------------
    // Lookup / mutation
    // ------------------------------------------------------------------

    /** Snapshot of all entries, in registration order. */
    public List<Entry> entries() {
        synchronized (lock) {
            return Collections.unmodifiableList(new ArrayList<>(entries.values()));
        }
    }

    /** The entry for group + name, or null if there is none. */
    public Entry find(String group, String name) {
        if (name == null) return null;
        String g = (group == null || group.isEmpty()) ? "Config" : group;
        synchronized (lock) {
            return entries.get(key(g, name));
        }
    }

    /**
     * First entry with this name in any group, or null. Used when a
     * dashboard request names a value without its group.
     */
    public Entry findByName(String name) {
        if (name == null) return null;
        synchronized (lock) {
            for (Entry entry : entries.values()) {
                if (entry.name().equals(name)) return entry;
            }
        }
        return null;
    }

    /** Every entry with this name, across groups (registration order). */
    public List<Entry> findAllByName(String name) {
        List<Entry> matches = new ArrayList<>();
        if (name == null) return matches;
        synchronized (lock) {
            for (Entry entry : entries.values()) {
                if (entry.name().equals(name)) matches.add(entry);
            }
        }
        return matches;
    }

    /**
     * Parses and writes one value by group + name.
     *
     * @return false if no such entry exists
     * @throws IllegalArgumentException if {@code rawValue} cannot be parsed
     */
    public boolean setValue(String group, String name, String rawValue) {
        Entry entry = find(group, name);
        if (entry == null) return false;
        entry.setFromString(rawValue);
        return true;
    }

    public int size() {
        synchronized (lock) {
            return entries.size();
        }
    }

    public void clear() {
        synchronized (lock) {
            entries.clear();
        }
    }

    private static String key(String group, String name) {
        return group.length() + ":" + group + name;
    }

    // ------------------------------------------------------------------
    // JSON + HTTP API
    // ------------------------------------------------------------------

    /** Grouped JSON of every entry with its current value; see class docs for the shape. */
    public String toJson() {
        Map<String, List<Entry>> byGroup = new LinkedHashMap<>();
        for (Entry entry : entries()) {
            List<Entry> list = byGroup.get(entry.group());
            if (list == null) {
                list = new ArrayList<>();
                byGroup.put(entry.group(), list);
            }
            list.add(entry);
        }
        StringBuilder sb = new StringBuilder("{\"groups\":{");
        boolean firstGroup = true;
        for (Map.Entry<String, List<Entry>> group : byGroup.entrySet()) {
            if (!firstGroup) sb.append(',');
            firstGroup = false;
            sb.append('"').append(Json.escape(group.getKey())).append("\":[");
            List<Entry> list = group.getValue();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                try {
                    sb.append(list.get(i).toJson());
                } catch (RuntimeException e) {
                    sb.append("{\"name\":\"")
                            .append(Json.escape(list.get(i).name()))
                            .append("\",\"value\":null,\"error\":\"")
                            .append(Json.escape(String.valueOf(e.getMessage())))
                            .append("\"}");
                }
            }
            sb.append(']');
        }
        sb.append("}}");
        return sb.toString();
    }

    /**
     * Handles the config API routes:
     * <ul>
     *   <li>{@code POST .../set} with a flat JSON body
     *       {@code {"group":"Shooter","name":"targetRpm","value":"3200"}}
     *       ({@code group} may be omitted only if the name is unique
     *       across groups — an ambiguous name is an error;
     *       {@code value} may be a JSON string, number, or boolean).
     *       Query parameters work too ({@code POST .../set?name=x&value=1},
     *       via {@link Request#param(String)}). Non-POST sets are
     *       rejected with 405.
     *       Replies {@code {"ok":true,"group":...,"name":...,"value":...}}
     *       with the value as stored after clamping, or
     *       {@code {"ok":false,"error":"..."}}.</li>
     *   <li>Any other route (conventionally {@code GET .../data}) replies
     *       with {@link #toJson()}.</li>
     * </ul>
     * Routing is by path suffix only, so it works whether the caller
     * passes the full path or just the route after the page id.
     */
    public Response handleApi(Request request) {
        String path = request == null ? "" : request.path();
        if (path == null) path = "";
        String trimmed = path.endsWith("/") && path.length() > 1
                ? path.substring(0, path.length() - 1) : path;
        if (!trimmed.equals("set") && !trimmed.endsWith("/set")) {
            return Response.json(toJson());
        }
        // Writes are POST-only: a GET (prefetch, crawler, pasted link)
        // must never change a config value.
        if (request == null || !"POST".equalsIgnoreCase(request.method())) {
            return Response.json(405,
                    errorJson("config set requires POST"));
        }
        // Request.param: query string first, flat JSON body as the
        // fallback, so both POST /set?name=x&value=1 and
        // POST /set {"name":"x","value":"1"} work.
        String group = request.param("group");
        String name = request.param("name");
        String value = request.param("value");
        if (name == null || name.isEmpty()) {
            return Response.json(400, errorJson("missing \"name\""));
        }
        if (value == null) {
            return Response.json(400, errorJson("missing \"value\""));
        }
        Entry entry;
        if (group != null && !group.isEmpty()) {
            entry = find(group, name);
            if (entry == null) {
                return Response.json(400, errorJson(
                        "no config value named \"" + name
                                + "\" in group \"" + group + "\""));
            }
        } else {
            List<Entry> matches = findAllByName(name);
            if (matches.isEmpty()) {
                return Response.json(400, errorJson(
                        "no config value named \"" + name + "\""));
            }
            if (matches.size() > 1) {
                // Group-less and ambiguous: writing the first match
                // would silently edit whichever registered first.
                StringBuilder groups = new StringBuilder();
                for (Entry match : matches) {
                    if (groups.length() > 0) groups.append(", ");
                    groups.append(match.group());
                }
                return Response.json(400, errorJson(
                        "config name \"" + name + "\" is ambiguous"
                                + " (in groups: " + groups
                                + "); specify \"group\""));
            }
            entry = matches.get(0);
        }
        try {
            entry.setFromString(value);
        } catch (IllegalArgumentException e) {
            return Response.json(400, errorJson(e.getMessage()));
        } catch (RuntimeException e) {
            Logger.warn("UtilDashboard config", "cannot set " + entry.name() + ": " + e);
            return Response.json(500, errorJson("could not write config value \"" + entry.name() + "\""));
        }
        String stored;
        try {
            stored = valueJson(entry.get());
        } catch (RuntimeException e) {
            // The write landed; only the read-back failed.
            stored = "null";
        }
        return Response.json("{\"ok\":true"
                + ",\"group\":\"" + Json.escape(entry.group()) + "\""
                + ",\"name\":\"" + Json.escape(entry.name()) + "\""
                + ",\"value\":" + stored + "}");
    }

    private static String errorJson(String message) {
        return "{\"ok\":false,\"error\":\""
                + Json.escape(message == null ? "error" : message) + "\"}";
    }

    // ------------------------------------------------------------------
    // Type conversion
    // ------------------------------------------------------------------

    /**
     * Parses {@code raw} into {@code type} and clamps numbers to
     * [{@code min}, {@code max}] (NaN bound = unbounded) and to the
     * type's own range. NaN/Infinity values are rejected. Integral
     * bounds apply as ceil(min)/floor(max), and longs are parsed
     * exactly (no double round-trip). Supports
     * double/float/int/long/short/byte/boolean/char/String and enums
     * (matched case-insensitively). Booleans accept
     * true/false/1/0/yes/no/on/off.
     *
     * @throws IllegalArgumentException on an unparseable value or unsupported type
     */
    public static Object convert(String raw, Class<?> type, double min, double max) {
        Objects.requireNonNull(type, "type");
        if (type == String.class) return raw;
        if (type.isArray()) {
            return convertArray(raw, type.getComponentType(), min, max);
        }
        if (raw == null) {
            throw new IllegalArgumentException("missing value for type " + typeName(type));
        }
        String text = raw.trim();
        double lo = normalizeMin(min);
        double hi = normalizeMax(max);
        if (!Double.isNaN(lo) && !Double.isNaN(hi) && lo > hi) {
            throw new IllegalArgumentException(
                    "min " + min + " is greater than max " + max);
        }
        try {
            if (type == double.class || type == Double.class) {
                return clamp(parseFinite(text, raw, type), lo, hi);
            }
            if (type == float.class || type == Float.class) {
                // Clamp into the float range too: 1e40 is a finite
                // double but would cast to Float Infinity.
                double effLo = Double.isNaN(lo) ? -Float.MAX_VALUE
                        : Math.max(lo, -Float.MAX_VALUE);
                double effHi = Double.isNaN(hi) ? Float.MAX_VALUE
                        : Math.min(hi, Float.MAX_VALUE);
                if (effLo > effHi) {
                    throw new IllegalArgumentException(
                            "no float value within [" + min + ", " + max + "]");
                }
                return (float) clamp(parseFinite(text, raw, type), effLo, effHi);
            }
            if (isIntegral(type)) {
                return convertIntegral(text, raw, type, lo, hi);
            }
            if (type == boolean.class || type == Boolean.class) {
                return parseBoolean(text);
            }
            if (type == char.class || type == Character.class) {
                if (text.length() != 1) {
                    throw new IllegalArgumentException("\"" + raw + "\" is not a single character");
                }
                return text.charAt(0);
            }
            if (type.isEnum()) {
                return parseEnum(text, type);
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "\"" + raw + "\" is not a valid " + typeName(type), e);
        }
        throw new IllegalArgumentException("unsupported config type " + type.getName());
    }

    /**
     * Parses a finite double. NaN/Infinity writes are rejected, not
     * stored: a NaN gain silently poisons every downstream
     * computation, and clamp() cannot order NaN anyway. (A value that
     * overflows double, e.g. {@code 1e999}, parses to Infinity and is
     * rejected the same way.)
     */
    private static double parseFinite(String text, String raw, Class<?> type) {
        double value = Double.parseDouble(text);
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new IllegalArgumentException(
                    "\"" + raw + "\" is not a finite " + typeName(type));
        }
        return value;
    }

    /**
     * Integral conversion without a double round-trip, so longs past
     * 2^53 keep every digit. Semantics, in order: the effective
     * bounds are ceil(min)/floor(max) intersected with the type range
     * (so an int with max 5.5 can never become 6); the value is
     * rounded half-up like {@link Math#round} ("7.0" and "7.6" from a
     * slider both work); then it is clamped into the effective
     * bounds, so overflow saturates at the type limit instead of
     * wrapping (999999999999 into an int is Integer.MAX_VALUE, not
     * a wrapped negative).
     */
    private static Object convertIntegral(String text, String raw,
                                          Class<?> type, double min, double max) {
        BigDecimal value;
        try {
            value = new BigDecimal(text);
        } catch (NumberFormatException e) {
            // Forms BigDecimal rejects but Double.parseDouble accepts
            // (hex floats, d/f suffixes): accept if finite. Precision
            // only matters for plain decimal text, handled above.
            value = BigDecimal.valueOf(parseFinite(text, raw, type));
        }
        BigDecimal typeLo = BigDecimal.valueOf(integralMin(type));
        BigDecimal typeHi = BigDecimal.valueOf(integralMax(type));
        BigDecimal effLo = typeLo;
        if (!Double.isNaN(min)) {
            effLo = effLo.max(BigDecimal.valueOf(min)
                    .setScale(0, RoundingMode.CEILING));
        }
        BigDecimal effHi = typeHi;
        if (!Double.isNaN(max)) {
            effHi = effHi.min(BigDecimal.valueOf(max)
                    .setScale(0, RoundingMode.FLOOR));
        }
        if (effLo.compareTo(effHi) > 0) {
            throw new IllegalArgumentException(
                    "no " + typeName(type) + " value within ["
                            + min + ", " + max + "]");
        }
        // Math.round semantics: floor(x + 0.5).
        BigDecimal rounded = value.add(new BigDecimal("0.5"))
                .setScale(0, RoundingMode.FLOOR);
        BigDecimal clamped = rounded.max(effLo).min(effHi);
        if (type == long.class || type == Long.class) return clamped.longValueExact();
        if (type == int.class || type == Integer.class) return clamped.intValueExact();
        if (type == short.class || type == Short.class) return clamped.shortValueExact();
        return clamped.byteValueExact();
    }

    private static boolean isIntegral(Class<?> type) {
        return type == long.class || type == Long.class
                || type == int.class || type == Integer.class
                || type == short.class || type == Short.class
                || type == byte.class || type == Byte.class;
    }

    private static long integralMin(Class<?> type) {
        if (type == long.class || type == Long.class) return Long.MIN_VALUE;
        if (type == int.class || type == Integer.class) return Integer.MIN_VALUE;
        if (type == short.class || type == Short.class) return Short.MIN_VALUE;
        return Byte.MIN_VALUE;
    }

    private static long integralMax(Class<?> type) {
        if (type == long.class || type == Long.class) return Long.MAX_VALUE;
        if (type == int.class || type == Integer.class) return Integer.MAX_VALUE;
        if (type == short.class || type == Short.class) return Short.MAX_VALUE;
        return Byte.MAX_VALUE;
    }

    /** -Infinity means "no lower bound" (stored as NaN); +Infinity is invalid. */
    private static double normalizeMin(double min) {
        if (min == Double.NEGATIVE_INFINITY) return Double.NaN;
        if (min == Double.POSITIVE_INFINITY) {
            throw new IllegalArgumentException("config min must be finite or NaN (unbounded)");
        }
        return min;
    }

    /** +Infinity means "no upper bound" (stored as NaN); -Infinity is invalid. */
    private static double normalizeMax(double max) {
        if (max == Double.POSITIVE_INFINITY) return Double.NaN;
        if (max == Double.NEGATIVE_INFINITY) {
            throw new IllegalArgumentException("config max must be finite or NaN (unbounded)");
        }
        return max;
    }

    /**
     * Rejects bounds no value of {@code type} can satisfy (an int in
     * [0.2, 0.8], a float in [1e40, 2e40]) at registration time
     * instead of on the first dashboard edit.
     */
    private static void validateBoundsHaveValue(Class<?> type, double min,
                                                double max, String name) {
        Class<?> scalar = type.isArray() ? type.getComponentType() : type;
        if (isIntegral(scalar)) {
            // Reuse the conversion bounds logic with a dummy value:
            // it throws exactly when the effective range is empty.
            convertIntegral("0", "0", scalar, min, max);
        } else if (scalar == float.class || scalar == Float.class) {
            double effLo = Double.isNaN(min) ? -Float.MAX_VALUE
                    : Math.max(min, -Float.MAX_VALUE);
            double effHi = Double.isNaN(max) ? Float.MAX_VALUE
                    : Math.min(max, Float.MAX_VALUE);
            if (effLo > effHi) {
                throw new IllegalArgumentException(
                        "no float value for \"" + name + "\" within ["
                                + min + ", " + max + "]");
            }
        }
    }

    /**
     * Parses {@code [1, 2, 3]} (or bare {@code 1,2,3}) into an array of
     * {@code componentType}, each element converted/clamped as a scalar.
     * String elements may be quoted; commas inside quotes are kept.
     */
    private static Object convertArray(String raw, Class<?> componentType,
                                       double min, double max) {
        if (raw == null) {
            throw new IllegalArgumentException("missing array value");
        }
        String text = raw.trim();
        if (text.startsWith("[") && text.endsWith("]")) {
            text = text.substring(1, text.length() - 1).trim();
        }
        List<String> parts = new ArrayList<>();
        if (!text.isEmpty()) {
            StringBuilder current = new StringBuilder();
            boolean inQuote = false;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '"' && (i == 0 || text.charAt(i - 1) != '\\')) {
                    inQuote = !inQuote;
                    current.append(c);
                } else if (c == ',' && !inQuote) {
                    parts.add(current.toString());
                    current.setLength(0);
                } else {
                    current.append(c);
                }
            }
            parts.add(current.toString());
        }
        Object array = Array.newInstance(componentType, parts.size());
        for (int i = 0; i < parts.size(); i++) {
            String part = parts.get(i).trim();
            if (part.length() >= 2 && part.startsWith("\"") && part.endsWith("\"")) {
                part = part.substring(1, part.length() - 1)
                        .replace("\\\"", "\"").replace("\\\\", "\\");
            }
            Array.set(array, i, convert(part, componentType, min, max));
        }
        return array;
    }

    /** Converts an already-typed value (e.g. from {@link Entry#set(Object)}). */
    static Object convertValue(Object value, Class<?> type, double min, double max) {
        if (value == null) {
            if (type.isPrimitive()) {
                throw new IllegalArgumentException("null is not a valid " + typeName(type));
            }
            return null;
        }
        if (value instanceof Number && isNumeric(type)) {
            return convert(value.toString(), type, min, max);
        }
        if (type.isArray() && value.getClass().isArray()) {
            // Rebuild element by element so clamping and the
            // NaN/Infinity rejection apply, instead of storing the
            // caller's array (which they could also mutate later).
            int length = Array.getLength(value);
            Object copy = Array.newInstance(type.getComponentType(), length);
            for (int i = 0; i < length; i++) {
                Array.set(copy, i, convertValue(Array.get(value, i),
                        type.getComponentType(), min, max));
            }
            return copy;
        }
        if (type.isInstance(value)) return value;
        if (type.isArray() && value instanceof Iterable) {
            StringBuilder raw = new StringBuilder("[");
            boolean first = true;
            for (Object element : (Iterable<?>) value) {
                if (!first) raw.append(',');
                first = false;
                raw.append(element);
            }
            return convert(raw.append(']').toString(), type, min, max);
        }
        // Boxed primitive arriving for a primitive-typed entry, etc.
        if (boxed(type).isInstance(value)) return value;
        return convert(value.toString(), type, min, max);
    }

    private static boolean parseBoolean(String text) {
        switch (text.toLowerCase(Locale.ROOT)) {
            case "true": case "1": case "yes": case "on":
                return true;
            case "false": case "0": case "no": case "off":
                return false;
            default:
                throw new IllegalArgumentException("\"" + text + "\" is not a valid boolean");
        }
    }

    private static Object parseEnum(String text, Class<?> type) {
        Object[] constants = type.getEnumConstants();
        StringBuilder options = new StringBuilder();
        for (Object constant : constants) {
            String name = ((Enum<?>) constant).name();
            if (name.equalsIgnoreCase(text)) return constant;
            if (options.length() > 0) options.append(", ");
            options.append(name);
        }
        throw new IllegalArgumentException("\"" + text + "\" is not a "
                + type.getSimpleName() + " (one of: " + options + ")");
    }

    private static double clamp(double value, double min, double max) {
        if (!Double.isNaN(min) && value < min) return min;
        if (!Double.isNaN(max) && value > max) return max;
        return value;
    }

    private static boolean isSupportedType(Class<?> type) {
        if (type.isArray()) {
            return isSupportedType(type.getComponentType())
                    && !type.getComponentType().isArray();
        }
        return isNumeric(type)
                || type == boolean.class || type == Boolean.class
                || type == char.class || type == Character.class
                || type == String.class
                || type.isEnum();
    }

    private static boolean isNumeric(Class<?> type) {
        return type == double.class || type == Double.class
                || type == float.class || type == Float.class
                || type == int.class || type == Integer.class
                || type == long.class || type == Long.class
                || type == short.class || type == Short.class
                || type == byte.class || type == Byte.class;
    }

    private static Class<?> boxed(Class<?> type) {
        if (!type.isPrimitive()) return type;
        if (type == double.class) return Double.class;
        if (type == float.class) return Float.class;
        if (type == int.class) return Integer.class;
        if (type == long.class) return Long.class;
        if (type == short.class) return Short.class;
        if (type == byte.class) return Byte.class;
        if (type == boolean.class) return Boolean.class;
        if (type == char.class) return Character.class;
        return type;
    }

    /** Short type label for the dashboard page: "double", "int", "boolean", "string", "enum", ... */
    static String typeName(Class<?> type) {
        if (type == String.class) return "string";
        if (type.isEnum()) return "enum";
        if (type.isArray()) return typeName(type.getComponentType()) + "[]";
        return boxed(type).getSimpleName().toLowerCase(Locale.ROOT);
    }

    /** JSON encoding of a current value: numbers/booleans raw, everything else quoted. */
    static String valueJson(Object value) {
        if (value == null) return "null";
        if (value.getClass().isArray()) {
            StringBuilder sb = new StringBuilder("[");
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                if (i > 0) sb.append(',');
                sb.append(valueJson(Array.get(value, i)));
            }
            return sb.append(']').toString();
        }
        if (value instanceof Double || value instanceof Float) {
            return numberJson(((Number) value).doubleValue());
        }
        // Integral types print exactly. A long past the JS safe
        // integer range (2^53-1) is quoted: as a bare JSON number
        // the browser would round it on parse and a save would
        // write the rounded value back. The UI edits longs as
        // text and the set path parses them exactly.
        if (value instanceof Long) {
            long v = (Long) value;
            return v > 9007199254740991L || v < -9007199254740991L
                    ? "\"" + v + "\"" : Long.toString(v);
        }
        if (value instanceof Number) return value.toString();
        if (value instanceof Boolean) return value.toString();
        if (value instanceof Enum) {
            return '"' + Json.escape(((Enum<?>) value).name()) + '"';
        }
        return '"' + Json.escape(value.toString()) + '"';
    }

    /** JSON number; integral values without a decimal point, non-finite quoted. */
    static String numberJson(double value) {
        if (Double.isNaN(value)) return "\"NaN\"";
        if (Double.isInfinite(value)) return value > 0 ? "\"Infinity\"" : "\"-Infinity\"";
        if (value == Math.floor(value) && Math.abs(value) < 1e15) {
            return Long.toString((long) value);
        }
        return Double.toString(value);
    }
}
