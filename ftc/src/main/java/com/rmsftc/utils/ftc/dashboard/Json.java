package com.rmsftc.utils.ftc.dashboard;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Minimal, dependency-free JSON helpers for the dashboard.
 *
 * <p>Writing: {@link #escape(String)} / {@link #quote(String)} for strings,
 * {@link #stringify(Object)} for arbitrary values (maps, iterables, arrays,
 * numbers, booleans, strings, {@code null}), and the {@link Builder} returned
 * by {@link #obj()} for building objects fluently.
 *
 * <p>Reading: {@link #parseFlat(String)} parses a (possibly nested) JSON
 * object into a flat {@code Map<String, String>}: string values are
 * unescaped, numbers/booleans keep their literal text, and nested
 * objects/arrays keep their raw JSON text. That is all the dashboard's
 * request bodies need; there is deliberately no full JSON DOM here.
 *
 * <p>Java 8, no dependencies.
 */
public final class Json {

    private Json() {
    }

    // ------------------------------------------------------------------
    // Writing
    // ------------------------------------------------------------------

    /**
     * Escapes a string for inclusion inside JSON double quotes.
     * The surrounding quotes are <em>not</em> included; use
     * {@link #quote(String)} for a complete JSON string literal.
     * {@code null} escapes to the empty string.
     */
    public static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                // Also escaped so JSON can be embedded in an HTML
                // <script> block (the SPA boot object) without a value
                // like "</script>" breaking out of it. JSON parsers
                // decode these back to the original characters.
                case '<': out.append("\\u003c"); break;
                case '>': out.append("\\u003e"); break;
                case '&': out.append("\\u0026"); break;
                case '\u2028': out.append("\\u2028"); break;
                case '\u2029': out.append("\\u2029"); break;
                default:
                    if (c < 0x20) {
                        out.append("\\u");
                        String hex = Integer.toHexString(c);
                        for (int pad = hex.length(); pad < 4; pad++) {
                            out.append('0');
                        }
                        out.append(hex);
                    } else {
                        out.append(c);
                    }
            }
        }
        return out.toString();
    }

    /** A complete JSON string literal, quotes included. {@code null} → {@code "null"}. */
    public static String quote(String value) {
        if (value == null) {
            return "null";
        }
        return "\"" + escape(value) + "\"";
    }

    /**
     * Serializes a value to JSON. Supported: {@code null}, {@link String}
     * (and other {@link CharSequence}s / enums, quoted), {@link Number},
     * {@link Boolean}, {@link Map} (keys via {@code String.valueOf}),
     * {@link Iterable}, and arrays (including primitive arrays).
     * Non-finite doubles/floats serialize as {@code null} (JSON has no
     * NaN/Infinity). Anything else is quoted via {@code String.valueOf}.
     */
    public static String stringify(Object value) {
        StringBuilder out = new StringBuilder();
        writeValue(out, value, 0,
                Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>()));
        return out.toString();
    }

    /** Nesting past this serializes as {@code null} instead of recursing. */
    private static final int MAX_DEPTH = 100;

    private static void writeValue(StringBuilder out, Object value, int depth,
                                   java.util.Set<Object> active) {
        if (depth > MAX_DEPTH) {
            out.append("null");
            return;
        }
        if (value == null) {
            out.append("null");
        } else if (value instanceof String || value instanceof CharSequence
                || value instanceof Enum) {
            out.append(quote(String.valueOf(value)));
        } else if (value instanceof Boolean) {
            out.append(((Boolean) value).booleanValue() ? "true" : "false");
        } else if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                out.append("null");
            } else if (value instanceof Double || value instanceof Float) {
                // Keep integral doubles tidy: 3.0 -> 3.0 is valid JSON, but
                // Double.toString is exact and simplest; keep it.
                out.append(value.toString());
            } else {
                out.append(value.toString());
            }
        } else if (value instanceof Map) {
            if (!active.add(value)) {
                out.append("null"); // cycle: a map containing itself
                return;
            }
            try {
                out.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                    if (!first) {
                        out.append(',');
                    }
                    first = false;
                    out.append(quote(String.valueOf(entry.getKey())));
                    out.append(':');
                    writeValue(out, entry.getValue(), depth + 1, active);
                }
                out.append('}');
            } finally {
                active.remove(value);
            }
        } else if (value instanceof Iterable) {
            if (!active.add(value)) {
                out.append("null");
                return;
            }
            try {
                out.append('[');
                boolean first = true;
                for (Object item : (Iterable<?>) value) {
                    if (!first) {
                        out.append(',');
                    }
                    first = false;
                    writeValue(out, item, depth + 1, active);
                }
                out.append(']');
            } finally {
                active.remove(value);
            }
        } else if (value.getClass().isArray()) {
            if (!active.add(value)) {
                out.append("null");
                return;
            }
            try {
                out.append('[');
                int length = Array.getLength(value);
                for (int i = 0; i < length; i++) {
                    if (i > 0) {
                        out.append(',');
                    }
                    writeValue(out, Array.get(value, i), depth + 1, active);
                }
                out.append(']');
            } finally {
                active.remove(value);
            }
        } else {
            out.append(quote(String.valueOf(value)));
        }
    }

    /** Serializes a map as a JSON object. {@code null} → {@code "{}"}. */
    public static String object(Map<String, ?> values) {
        if (values == null) {
            return "{}";
        }
        return stringify(values);
    }

    /**
     * Builds a JSON object from alternating keys and values:
     * {@code Json.object("name", "RedAuto", "running", true)}.
     * A trailing key without a value gets {@code null}.
     */
    public static String object(Object... keysAndValues) {
        Builder builder = obj();
        if (keysAndValues != null) {
            for (int i = 0; i < keysAndValues.length; i += 2) {
                Object value = i + 1 < keysAndValues.length ? keysAndValues[i + 1] : null;
                builder.put(String.valueOf(keysAndValues[i]), value);
            }
        }
        return builder.build();
    }

    /** Serializes items as a JSON array. */
    public static String array(Iterable<?> values) {
        return stringify(values == null ? new ArrayList<Object>() : values);
    }

    /** Serializes items as a JSON array. */
    public static String array(Object... values) {
        List<Object> list = new ArrayList<Object>();
        if (values != null) {
            for (Object value : values) {
                list.add(value);
            }
        }
        return stringify(list);
    }

    /** Starts a fluent object builder: {@code Json.obj().put("a", 1).build()}. */
    public static Builder obj() {
        return new Builder();
    }

    /** Fluent JSON object builder; insertion order is preserved. */
    public static final class Builder {
        private final LinkedHashMap<String, Object> values =
                new LinkedHashMap<String, Object>();

        private Builder() {
        }

        /** Adds/replaces a field. Values go through {@link Json#stringify}. */
        public Builder put(String key, Object value) {
            values.put(key, value);
            return this;
        }

        /**
         * Adds a field whose value is already JSON text (embedded verbatim).
         * {@code null}/empty becomes {@code null}. Only pass JSON you built
         * or validated yourself.
         */
        public Builder putRaw(String key, String rawJson) {
            values.put(key, new Raw(rawJson));
            return this;
        }

        /** The finished JSON object text. */
        public String build() {
            StringBuilder out = new StringBuilder();
            out.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> entry : values.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append(quote(String.valueOf(entry.getKey())));
                out.append(':');
                Object value = entry.getValue();
                if (value instanceof Raw) {
                    String raw = ((Raw) value).json;
                    out.append(raw == null || raw.trim().isEmpty() ? "null" : raw);
                } else {
                    writeValue(out, value, 0, Collections.newSetFromMap(
                            new IdentityHashMap<Object, Boolean>()));
                }
            }
            out.append('}');
            return out.toString();
        }

        @Override
        public String toString() {
            return build();
        }
    }

    private static final class Raw {
        final String json;

        Raw(String json) {
            this.json = json;
        }
    }

    // ------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------

    /**
     * Parses a JSON object into a flat map. String values are unescaped;
     * number/boolean/{@code null} values keep their literal text
     * ({@code "42"}, {@code "true"}, {@code "null"}); nested objects and
     * arrays keep their raw JSON text (parse again with this method if
     * needed). Malformed input yields whatever was parsed before the
     * problem, or an empty map — this never throws.
     */
    public static Map<String, String> parseFlat(String json) {
        LinkedHashMap<String, String> result = new LinkedHashMap<String, String>();
        if (json == null) {
            return result;
        }
        Parser parser = new Parser(json);
        parser.skipWhitespace();
        if (!parser.consume('{')) {
            return result;
        }
        parser.skipWhitespace();
        if (parser.consume('}')) {
            return result;
        }
        while (!parser.atEnd()) {
            parser.skipWhitespace();
            String key = parser.parseString();
            if (key == null) {
                break;
            }
            parser.skipWhitespace();
            if (!parser.consume(':')) {
                break;
            }
            parser.skipWhitespace();
            String value = parser.parseValueAsText();
            if (value == null) {
                break; // malformed value: do not manufacture an entry
            }
            result.put(key, value);
            parser.skipWhitespace();
            if (parser.consume('}')) {
                break;
            }
            if (!parser.consume(',')) {
                break;
            }
        }
        return result;
    }

    /** Alias for {@link #parseFlat(String)}. */
    public static Map<String, String> parseObject(String json) {
        return parseFlat(json);
    }

    /** Reads one string field from a JSON object, or {@code fallback}. */
    public static String getString(String json, String key, String fallback) {
        String value = parseFlat(json).get(key);
        return value == null || "null".equals(value) ? fallback : value;
    }

    /** Reads one numeric field from a JSON object, or {@code fallback}. */
    public static double getDouble(String json, String key, double fallback) {
        String value = parseFlat(json).get(key);
        if (value == null) {
            return fallback;
        }
        // Double.parseDouble also accepts "NaN", "Infinity", hex and
        // suffixed forms, none of which are JSON numbers.
        if (!value.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) {
            return fallback;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Reads one boolean field from a JSON object, or {@code fallback}. */
    public static boolean getBoolean(String json, String key, boolean fallback) {
        String value = parseFlat(json).get(key);
        if ("true".equals(value)) {
            return true;
        }
        if ("false".equals(value)) {
            return false;
        }
        return fallback;
    }

    /** True if the text looks like a JSON object or array literal. */
    public static boolean looksLikeJson(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        return (trimmed.startsWith("{") && trimmed.endsWith("}"))
                || (trimmed.startsWith("[") && trimmed.endsWith("]"));
    }

    /**
     * True if the text is exactly one well-formed JSON value (object,
     * array, string, number, {@code true}/{@code false}/{@code null}),
     * with nothing but whitespace around it. Unlike
     * {@link #looksLikeJson(String)} this actually parses, so
     * {@code "{\"a\":1} garbage}"} and {@code "{not json}"} are false.
     * Use it before embedding untrusted text verbatim into a larger
     * JSON document. Nesting is capped, so hostile input cannot blow
     * the stack.
     */
    public static boolean isValidJson(String text) {
        if (text == null) {
            return false;
        }
        Validator validator = new Validator(text);
        validator.skipWhitespace();
        if (!validator.value(0)) {
            return false;
        }
        validator.skipWhitespace();
        return validator.atEnd();
    }

    private static final class Validator {
        private final String text;
        private int pos;

        Validator(String text) {
            this.text = text;
        }

        boolean atEnd() {
            return pos >= text.length();
        }

        void skipWhitespace() {
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        boolean value(int depth) {
            if (depth > MAX_DEPTH || pos >= text.length()) {
                return false;
            }
            char c = text.charAt(pos);
            switch (c) {
                case '{': return object(depth);
                case '[': return array(depth);
                case '"': return string();
                case 't': return literal("true");
                case 'f': return literal("false");
                case 'n': return literal("null");
                default: return number();
            }
        }

        private boolean object(int depth) {
            pos++; // {
            skipWhitespace();
            if (consume('}')) {
                return true;
            }
            while (true) {
                skipWhitespace();
                if (!string()) {
                    return false;
                }
                skipWhitespace();
                if (!consume(':')) {
                    return false;
                }
                skipWhitespace();
                if (!value(depth + 1)) {
                    return false;
                }
                skipWhitespace();
                if (consume('}')) {
                    return true;
                }
                if (!consume(',')) {
                    return false;
                }
            }
        }

        private boolean array(int depth) {
            pos++; // [
            skipWhitespace();
            if (consume(']')) {
                return true;
            }
            while (true) {
                skipWhitespace();
                if (!value(depth + 1)) {
                    return false;
                }
                skipWhitespace();
                if (consume(']')) {
                    return true;
                }
                if (!consume(',')) {
                    return false;
                }
            }
        }

        private boolean string() {
            if (pos >= text.length() || text.charAt(pos) != '"') {
                return false;
            }
            pos++;
            while (pos < text.length()) {
                char c = text.charAt(pos++);
                if (c == '"') {
                    return true;
                }
                if (c < 0x20) {
                    return false;
                }
                if (c == '\\') {
                    if (pos >= text.length()) {
                        return false;
                    }
                    char esc = text.charAt(pos++);
                    if ("\"\\/bfnrt".indexOf(esc) >= 0) {
                        continue;
                    }
                    if (esc == 'u' && pos + 4 <= text.length()) {
                        for (int i = 0; i < 4; i++) {
                            if (!isAsciiHex(text.charAt(pos + i))) {
                                return false;
                            }
                        }
                        pos += 4;
                        continue;
                    }
                    return false;
                }
            }
            return false;
        }

        private boolean literal(String word) {
            if (text.regionMatches(pos, word, 0, word.length())) {
                pos += word.length();
                return true;
            }
            return false;
        }

        private boolean number() {
            int start = pos;
            if (pos < text.length() && text.charAt(pos) == '-') {
                pos++;
            }
            if (pos >= text.length()) {
                return false;
            }
            if (text.charAt(pos) == '0') {
                pos++;
            } else if (text.charAt(pos) >= '1' && text.charAt(pos) <= '9') {
                while (pos < text.length()
                        && isAsciiDigit(text.charAt(pos))) {
                    pos++;
                }
            } else {
                return false;
            }
            if (pos < text.length() && text.charAt(pos) == '.') {
                pos++;
                if (pos >= text.length()
                        || !isAsciiDigit(text.charAt(pos))) {
                    return false;
                }
                while (pos < text.length()
                        && isAsciiDigit(text.charAt(pos))) {
                    pos++;
                }
            }
            if (pos < text.length()
                    && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
                pos++;
                if (pos < text.length()
                        && (text.charAt(pos) == '+' || text.charAt(pos) == '-')) {
                    pos++;
                }
                if (pos >= text.length()
                        || !isAsciiDigit(text.charAt(pos))) {
                    return false;
                }
                while (pos < text.length()
                        && isAsciiDigit(text.charAt(pos))) {
                    pos++;
                }
            }
            return pos > start;
        }

        private boolean consume(char expected) {
            if (pos < text.length() && text.charAt(pos) == expected) {
                pos++;
                return true;
            }
            return false;
        }
    }

    private static boolean isAsciiDigit(char c) { return c >= '0' && c <= '9'; }
    private static boolean isAsciiHex(char c) {
        return isAsciiDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    private static final class Parser {
        private final String text;
        private int pos;

        Parser(String text) {
            this.text = text;
        }

        boolean atEnd() {
            return pos >= text.length();
        }

        void skipWhitespace() {
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        boolean consume(char expected) {
            if (pos < text.length() && text.charAt(pos) == expected) {
                pos++;
                return true;
            }
            return false;
        }

        /** Parses a JSON string at the cursor; {@code null} if there is none. */
        String parseString() {
            if (pos >= text.length() || text.charAt(pos) != '"') {
                return null;
            }
            pos++; // opening quote
            StringBuilder out = new StringBuilder();
            while (pos < text.length()) {
                char c = text.charAt(pos++);
                if (c == '"') {
                    return out.toString();
                }
                if (c == '\\' && pos < text.length()) {
                    char esc = text.charAt(pos++);
                    switch (esc) {
                        case '"': out.append('"'); break;
                        case '\\': out.append('\\'); break;
                        case '/': out.append('/'); break;
                        case 'b': out.append('\b'); break;
                        case 'f': out.append('\f'); break;
                        case 'n': out.append('\n'); break;
                        case 'r': out.append('\r'); break;
                        case 't': out.append('\t'); break;
                        case 'u':
                            if (pos + 4 <= text.length()) {
                                try {
                                    out.append((char) Integer.parseInt(
                                            text.substring(pos, pos + 4), 16));
                                } catch (NumberFormatException e) {
                                    out.append('?');
                                }
                                pos += 4;
                            }
                            break;
                        default: return null; // invalid escape
                    }
                } else if (c < 0x20) {
                    return null;
                } else {
                    out.append(c);
                }
            }
            return null; // unterminated string: malformed, not a value
        }

        /**
         * Parses one value and returns it as flat text: unescaped for
         * strings, literal for numbers/booleans/null, raw JSON for
         * nested objects/arrays.
         */
        String parseValueAsText() {
            if (pos >= text.length()) {
                return "";
            }
            char c = text.charAt(pos);
            if (c == '"') {
                return parseString();
            }
            if (c == '{' || c == '[') {
                int start = pos;
                if (!skipNested()) return null;
                String raw = text.substring(start, pos);
                return isValidJson(raw) ? raw : null;
            }
            int start = pos;
            while (pos < text.length()) {
                char ch = text.charAt(pos);
                if (ch == ',' || ch == '}' || ch == ']' || ch == ' '
                        || ch == '\t' || ch == '\n' || ch == '\r') {
                    break;
                }
                pos++;
            }
            String token = text.substring(start, pos);
            if ("true".equals(token) || "false".equals(token)
                    || "null".equals(token)
                    || token.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) {
                return token;
            }
            return null;
        }

        /** Advances past a balanced {...} or [...] starting at the cursor. */
        private boolean skipNested() {
            int depth = 0;
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == '"') {
                    if (parseString() == null) return false;
                    continue;
                }
                pos++;
                if (c == '{' || c == '[') {
                    depth++;
                } else if (c == '}' || c == ']') {
                    depth--;
                    if (depth == 0) {
                        return true;
                    }
                    if (depth < 0) return false;
                }
            }
            return false;
        }
    }
}
