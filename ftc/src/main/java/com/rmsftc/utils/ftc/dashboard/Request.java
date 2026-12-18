package com.rmsftc.utils.ftc.dashboard;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * One HTTP request handed to a {@link Page#onApi(Request)} handler.
 *
 * <p>{@link #path} is the URL-decoded path with no query string. When a
 * request is delegated to a page ({@code /api/page/<id>/...}), the server
 * first offers it with {@code path} set to the part after the page id
 * (for example {@code "/data"} or {@code "/set"}) and {@link #fullPath}
 * holding the complete path; if the page declines (returns {@code null},
 * or 404 to a GET/HEAD) it is offered again with {@code path == fullPath}.
 * Either convention therefore works in page code, and {@link #subPath}
 * always holds the after-the-page-id part.
 *
 * <p>Fields are public for brevity; matching accessor methods
 * ({@link #method()}, {@link #path()}, …) and bean-style getters are
 * provided too.
 */
public final class Request {

    /** HTTP method, upper-case (GET, POST, …). */
    public final String method;

    /** URL-decoded path, no query string. See class docs for page delegation. */
    public final String path;

    /** The complete URL-decoded request path, before any page delegation. */
    public final String fullPath;

    /**
     * For page-delegated requests, the path after {@code /api/page/<id>}
     * (for example {@code "/data"}; {@code "/"} when there is none).
     * Equal to {@link #path} for non-delegated requests.
     */
    public final String subPath;

    /** Decoded query parameters, in order. Never {@code null}. */
    public final Map<String, String> query;

    /** Request headers; lookup via {@link #header(String)} is case-insensitive. */
    public final Map<String, String> headers;

    /** Request body decoded as UTF-8; empty string when there is none. */
    public final String body;

    public Request(String method, String path, Map<String, String> query,
                   Map<String, String> headers, String body) {
        this(method, path, path, path, query, headers, body);
    }

    public Request(String method, String path, String fullPath, String subPath,
                   Map<String, String> query, Map<String, String> headers, String body) {
        this.method = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
        this.path = normalize(path);
        this.fullPath = normalize(fullPath);
        this.subPath = normalize(subPath);
        this.query = query == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(query));
        TreeMap<String, String> copy =
                new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        if (headers != null) {
            copy.putAll(headers);
        }
        this.headers = Collections.unmodifiableMap(copy);
        this.body = body == null ? "" : body;
    }

    private static String normalize(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        return path.startsWith("/") ? path : "/" + path;
    }

    /** A copy of this request with a different {@link #path} (same everything else). */
    public Request withPath(String newPath) {
        return new Request(method, newPath, fullPath, subPath, query, headers, body);
    }

    public String method() {
        return method;
    }

    public String path() {
        return path;
    }

    public String fullPath() {
        return fullPath;
    }

    public String subPath() {
        return subPath;
    }

    public Map<String, String> query() {
        return query;
    }

    public Map<String, String> headers() {
        return headers;
    }

    public String body() {
        return body;
    }

    public String getMethod() {
        return method;
    }

    public String getPath() {
        return path;
    }

    public Map<String, String> getQuery() {
        return query;
    }

    public String getBody() {
        return body;
    }

    /** Header value by name (case-insensitive), or {@code null}. */
    public String header(String name) {
        return name == null ? null : headers.get(name);
    }

    /** Query parameter value, or {@code null}. */
    public String queryParam(String name) {
        return name == null ? null : query.get(name);
    }

    /** Query parameter value, or {@code fallback} when absent. */
    public String queryParam(String name, String fallback) {
        String value = query.get(name);
        return value == null ? fallback : value;
    }

    /**
     * A parameter from the query string, falling back to a flat JSON body
     * field of the same name. This lets page handlers accept both
     * {@code POST /set?name=x&value=1} and {@code POST /set {"name":"x",…}}.
     */
    public String param(String name) {
        if (name == null) {
            return null;
        }
        String value = query.get(name);
        if (value != null) {
            return value;
        }
        if (!body.isEmpty()) {
            return Json.parseFlat(body).get(name);
        }
        return null;
    }

    /** {@link #param(String)} with a fallback. */
    public String param(String name, String fallback) {
        String value = param(name);
        return value == null ? fallback : value;
    }

    /** The flat-parsed JSON body (empty map when the body is not a JSON object). */
    public Map<String, String> jsonBody() {
        return Json.parseFlat(body);
    }

    public boolean isGet() {
        return "GET".equals(method);
    }

    public boolean isPost() {
        return "POST".equals(method);
    }

    @Override
    public String toString() {
        return method + " " + fullPath;
    }
}
