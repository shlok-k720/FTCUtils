package com.rmsftc.utils.ftc.dashboard;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * One HTTP response returned from a {@link Page#onApi(Request)} handler.
 *
 * <p>Use the factories: {@link #json(String)}, {@link #html(String)},
 * {@link #text(String)}, {@link #notFound()}, {@link #redirect(String)},
 * {@link #file(File)} / {@link #download(File)}. Extra headers can be
 * added with {@link #header(String, String)} (returns {@code this}).
 */
public final class Response {

    public static final String JSON = "application/json; charset=utf-8";
    public static final String HTML = "text/html; charset=utf-8";
    public static final String TEXT = "text/plain; charset=utf-8";
    public static final String CSS = "text/css; charset=utf-8";
    public static final String JAVASCRIPT = "application/javascript; charset=utf-8";

    /** HTTP status code. */
    public final int status;

    /** Content-Type header value. */
    public final String contentType;

    /**
     * Raw body bytes. Never {@code null}. Empty for file-backed
     * responses ({@link #file(File)} / {@link #download(File)}), whose
     * bytes the server streams from disk instead of holding in memory;
     * use {@link #body()} / {@link #bodyBytes()} if you need them here.
     */
    public final byte[] bodyBytes;

    /** File streamed by the server, or {@code null} for in-memory bodies. */
    final File fileBody;

    /** Bytes the server will send: file length at construction, else body
     *  length; -1 for streaming bodies (length unknown, connection close
     *  ends the body — e.g. an MJPEG camera feed). */
    final long contentLength;

    /** Streaming body writer, or {@code null} for in-memory/file bodies. */
    final StreamWriter streamWriter;

    /**
     * Writes a streaming response body. Runs on the connection thread;
     * return to end the body, throw {@link IOException} (e.g. the client
     * disconnected mid-stream) to abort it. Flush after each chunk that
     * should reach the browser promptly (one MJPEG frame, say).
     */
    public interface StreamWriter {
        void write(OutputStream out) throws IOException;
    }

    private final LinkedHashMap<String, String> headers =
            new LinkedHashMap<String, String>();

    public Response(int status, String contentType, byte[] bodyBytes) {
        this(status, contentType, bodyBytes, null);
    }

    private Response(int status, String contentType, byte[] bodyBytes, File fileBody) {
        this(status, contentType, bodyBytes, fileBody, null);
    }

    private Response(int status, String contentType, byte[] bodyBytes,
                     File fileBody, StreamWriter streamWriter) {
        if (status < 100 || status > 599) {
            throw new IllegalArgumentException(
                    "HTTP status must be 100-599, got " + status);
        }
        this.status = status;
        this.contentType = contentType == null ? TEXT
                : requireHeaderValue("Content-Type", contentType);
        this.bodyBytes = bodyBytes == null ? new byte[0] : bodyBytes;
        this.fileBody = fileBody;
        this.streamWriter = streamWriter;
        this.contentLength = streamWriter != null ? -1
                : fileBody != null
                        ? fileBody.length() : this.bodyBytes.length;
    }

    /**
     * Rejects CR/LF and other control characters, which would let a
     * value smuggle extra response headers (response splitting) when
     * it comes from request data, a file name, a redirect target, …
     */
    static String requireHeaderValue(String name, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c < 0x20 && c != '\t') || c == 0x7F) {
                throw new IllegalArgumentException(
                        "control character in " + name + " header value");
            }
        }
        return value;
    }

    private static String requireHeaderName(String name) {
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean token = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'
                    || c >= '0' && c <= '9'
                    || "!#$%&'*+-.^_`|~".indexOf(c) >= 0;
            if (!token) {
                throw new IllegalArgumentException(
                        "invalid HTTP header name: " + name);
            }
        }
        if (name.isEmpty()) {
            throw new IllegalArgumentException("empty HTTP header name");
        }
        return name;
    }

    public Response(int status, String contentType, String body) {
        this(status, contentType,
                body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------
    // Factories
    // ------------------------------------------------------------------

    /** 200 with a JSON body. {@code null} becomes {@code "{}"}. */
    public static Response json(String json) {
        return new Response(200, JSON, json == null ? "{}" : json);
    }

    /** The given status with a JSON body. */
    public static Response json(int status, String json) {
        return new Response(status, JSON, json == null ? "{}" : json);
    }

    /** 200 with an HTML body. */
    public static Response html(String html) {
        return new Response(200, HTML, html == null ? "" : html);
    }

    /** 200 with a plain-text body. */
    public static Response text(String text) {
        return new Response(200, TEXT, text == null ? "" : text);
    }

    /** 200 with {@code {"ok":true}}. */
    public static Response ok() {
        return json("{\"ok\":true}");
    }

    /** 404 with a JSON error body. */
    public static Response notFound() {
        return notFound("not found");
    }

    /** 404 with a JSON error body carrying {@code message}. */
    public static Response notFound(String message) {
        return json(404, Json.object("ok", false, "error",
                message == null ? "not found" : message));
    }

    /** An error status with a JSON {@code {"ok":false,"error":…}} body. */
    public static Response error(int status, String message) {
        return json(status, Json.object("ok", false, "error",
                message == null ? statusText(status) : message));
    }

    /** 302 redirect to {@code url}. */
    public static Response redirect(String url) {
        Response response = new Response(302, TEXT, "");
        response.header("Location", url == null ? "/" : url);
        return response;
    }

    /**
     * A streaming body of unknown length (no Content-Length; the
     * connection close ends it). For live feeds such as MJPEG:
     * {@code Response.stream("multipart/x-mixed-replace; boundary=frame",
     * out -> { ...write frames, flush each... })}. The writer runs on
     * the connection thread until it returns or the client disconnects
     * (writes then throw {@link IOException}).
     */
    public static Response stream(String contentType, StreamWriter writer) {
        if (writer == null) {
            throw new IllegalArgumentException("stream writer must not be null");
        }
        return new Response(200, contentType, null, null, writer);
    }

    /** Raw bytes with an explicit content type. */
    public static Response bytes(int status, String contentType, byte[] body) {
        return new Response(status, contentType, body);
    }

    /**
     * Serves a file inline (content type guessed from the extension).
     * A missing/unreadable file yields 404.
     */
    public static Response file(File file) {
        return file(file, null, false);
    }

    /** Serves a file inline with an explicit content type. */
    public static Response file(File file, String contentType) {
        return file(file, contentType, false);
    }

    /**
     * Serves a file as an attachment download
     * ({@code Content-Disposition: attachment; filename="…"}).
     * A missing/unreadable file yields 404.
     */
    public static Response download(File file) {
        return file(file, null, true);
    }

    /** Serves raw bytes as an attachment download named {@code fileName}. */
    public static Response download(byte[] body, String fileName, String contentType) {
        Response response = new Response(200,
                contentType == null ? "application/octet-stream" : contentType, body);
        response.header("Content-Disposition",
                "attachment; filename=\"" + sanitizeFileName(fileName) + "\"");
        return response;
    }

    private static Response file(File file, String contentType, boolean attachment) {
        if (file == null || !file.isFile()) {
            return notFound("file not found");
        }
        if (!file.canRead()) {
            return error(500, "could not read file: " + file.getName());
        }
        // Streamed by the server: a log file can be far larger than
        // the heap a robot app should spend on one download.
        Response response = new Response(200,
                contentType == null ? guessContentType(file.getName()) : contentType,
                null, file);
        if (attachment) {
            response.header("Content-Disposition",
                    "attachment; filename=\"" + sanitizeFileName(file.getName()) + "\"");
        }
        return response;
    }

    private static String sanitizeFileName(String name) {
        if (name == null || name.isEmpty()) {
            return "download";
        }
        return name.replace('"', '_').replace('\\', '_')
                .replace('\r', '_').replace('\n', '_');
    }

    /** Best-effort content type from a file name's extension. */
    public static String guessContentType(String fileName) {
        if (fileName == null) {
            return "application/octet-stream";
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return HTML;
        if (lower.endsWith(".css")) return CSS;
        if (lower.endsWith(".js")) return JAVASCRIPT;
        if (lower.endsWith(".json")) return JSON;
        if (lower.endsWith(".txt") || lower.endsWith(".log")) return TEXT;
        if (lower.endsWith(".csv")) return "text/csv; charset=utf-8";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".ico")) return "image/x-icon";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".zip")) return "application/zip";
        return "application/octet-stream";
    }

    // ------------------------------------------------------------------
    // Accessors
    // ------------------------------------------------------------------

    /** Adds/replaces a response header; returns {@code this} for chaining. */
    public Response header(String name, String value) {
        if (name != null && value != null) {
            synchronized (headers) {
                headers.put(requireHeaderName(name),
                        requireHeaderValue(name, value));
            }
        }
        return this;
    }

    /**
     * Extra response headers (not including Content-Type/Length).
     * A snapshot copy: mutating it does not change this response, and
     * the server can iterate it while other threads add headers.
     */
    public Map<String, String> headers() {
        synchronized (headers) {
            return new LinkedHashMap<String, String>(headers);
        }
    }

    public int status() {
        return status;
    }

    public String contentType() {
        return contentType;
    }

    /** Body decoded as UTF-8. Reads the file for file-backed responses. */
    public String body() {
        return new String(bodyBytes(), StandardCharsets.UTF_8);
    }

    /**
     * Body bytes. For file-backed responses this reads the whole file
     * into memory — the server itself streams it, so only call this
     * for files you know are small.
     */
    public byte[] bodyBytes() {
        if (fileBody == null) {
            return bodyBytes;
        }
        try (FileInputStream in = new FileInputStream(fileBody)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    public int getStatus() {
        return status;
    }

    public String getContentType() {
        return contentType;
    }

    public String getBody() {
        return body();
    }

    /** Reason phrase for common status codes. */
    public static String statusText(int status) {
        switch (status) {
            case 200: return "OK";
            case 201: return "Created";
            case 204: return "No Content";
            case 301: return "Moved Permanently";
            case 302: return "Found";
            case 304: return "Not Modified";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 409: return "Conflict";
            case 413: return "Payload Too Large";
            case 417: return "Expectation Failed";
            case 431: return "Request Header Fields Too Large";
            case 500: return "Internal Server Error";
            case 501: return "Not Implemented";
            default: return "Status";
        }
    }

    @Override
    public String toString() {
        return status + " " + contentType + " (" + (contentLength < 0 ? "streaming" : contentLength + " bytes") + ")";
    }
}
