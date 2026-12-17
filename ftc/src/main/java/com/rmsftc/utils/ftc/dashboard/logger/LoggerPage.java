package com.rmsftc.utils.ftc.dashboard.logger;

import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;
import com.rmsftc.utils.logger.FileLogSystem;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.Objects;

/**
 * Download (and delete) log files from the browser — the
 * UtilDashboard replacement for the old standalone
 * {@code LogDownloadServer}, which needed its own port and HTTP
 * stack. Add it to the dashboard and the files are one click away
 * in the pit, no cable:
 *
 * <pre>
 * dashboard.addPage(new LoggerPage(
 *         new File(FileLogSystem.DEFAULT_DIRECTORY)));
 * </pre>
 *
 * <p>Rendered by the web UI itself (built-in page type), so
 * {@link #html()} stays empty.
 *
 * <p>Only regular files <em>directly inside</em> the directory are
 * listed, served, or deleted: names with a path separator, a
 * parent reference ({@code ..}), or a canonical path outside the
 * directory (symlink escapes included) are rejected. There is no
 * extra authentication beyond whatever the dashboard itself does,
 * so do not point it at a directory with anything sensitive, and
 * check the current FTC game manual / event rules on wireless
 * communication before running a dashboard at a competition — it
 * is a pit/practice helper.
 *
 * <p>API:
 * <ul>
 *   <li>{@code GET /api/page/logger/data} (or {@code list}) —
 *       {@code {"directory":...,"files":[{"name":...,"size":...,
 *       "modified":...}, ...]}}, newest first</li>
 *   <li>{@code GET /api/page/logger/download?name=<file>} — the file's bytes as an
 *       attachment (also {@code download/<file>})</li>
 *   <li>{@code POST /api/page/logger/delete?name=<file>} — deletes the file and
 *       answers with the fresh list (name may also be a JSON
 *       {@code {"name":...}} body)</li>
 * </ul>
 */
public class LoggerPage extends Page {

    private final File directory;

    /** A page over {@link FileLogSystem#DEFAULT_DIRECTORY}. */
    public LoggerPage() {
        this(new File(FileLogSystem.DEFAULT_DIRECTORY));
    }

    public LoggerPage(File directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /** The directory whose files this page serves. */
    public File directory() {
        return directory;
    }

    @Override
    public String id() {
        return "logger";
    }

    @Override
    public String title() {
        // "Log Files", not "Logger": the live log stream is the Logcat
        // page; this page lists/downloads/deletes log files. The id
        // stays "logger" so URLs and built-in rendering are unchanged.
        return "Log Files";
    }

    @Override
    public String description() {
        return "Download and delete log files from the robot.";
    }

    @Override
    public int order() {
        return 60;
    }

    @Override
    public Response onApi(Request request) {
        String route = route(request);
        if (route.isEmpty() || "data".equals(route) || "list".equals(route)) {
            return Response.json(listJson());
        }
        if ("download".equals(route)) {
            return download(nameOf(request));
        }
        if ("delete".equals(route)
                && "POST".equalsIgnoreCase(request.method())) {
            return delete(nameOf(request));
        }
        return Response.notFound();
    }

    @Override
    public void onMessage(String message) {
        // Downloads/deletes go through the API (they need a real
        // HTTP response); messages have nothing to add.
    }

    /** The {@code data} payload: directory plus its files, newest first. */
    public String listJson() {
        StringBuilder json = new StringBuilder();
        json.append("{\"directory\":")
                .append(quoted(directory.getPath()))
                .append(",\"files\":[");
        File[] files = directory.listFiles();
        if (files != null) {
            Arrays.sort(files, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    int byModified = Long.compare(
                            b.lastModified(), a.lastModified());
                    return byModified != 0 ? byModified
                            : a.getName().compareTo(b.getName());
                }
            });
            boolean first = true;
            for (File file : files) {
                if (!file.isFile()) {
                    continue;
                }
                if (!first) {
                    json.append(',');
                }
                first = false;
                json.append("{\"name\":").append(quoted(file.getName()))
                        .append(",\"size\":").append(file.length())
                        .append(",\"modified\":").append(file.lastModified())
                        .append(",\"url\":").append(quoted(
                                "/api/page/logger/download?name="
                                        + urlEncode(file.getName())))
                        .append('}');
            }
        }
        return json.append("]}").toString();
    }

    /**
     * The file for {@code name} when it is a plain filename
     * directly inside the directory; null for anything with a path
     * separator, a parent reference, or a canonical path outside
     * the directory. Existence is not checked here.
     */
    public File resolveFile(String name) {
        if (name == null) {
            return null;
        }
        String decoded = percentDecode(name.trim());
        if (decoded.isEmpty() || decoded.indexOf('/') >= 0
                || decoded.indexOf('\\') >= 0
                || decoded.contains("..")
                || decoded.indexOf('\0') >= 0) {
            return null;
        }
        try {
            File file = new File(directory, decoded);
            File canonicalDir = directory.getCanonicalFile();
            File canonicalFile = file.getCanonicalFile();
            if (!canonicalDir.equals(canonicalFile.getParentFile())) {
                return null;
            }
            return file;
        } catch (IOException e) {
            return null;
        }
    }

    private Response download(String name) {
        File file = resolveFile(name);
        if (file == null || !file.isFile()) {
            return Response.notFound();
        }
        // Attachment response with guessed content type; a read
        // failure inside is a 500, not a silent empty download.
        return Response.download(file);
    }

    private Response delete(String name) {
        File file = resolveFile(name);
        if (file == null || !file.isFile()) {
            return Response.notFound();
        }
        if (!file.delete()) {
            return Response.text("Could not delete " + file.getName() + "\n");
        }
        return Response.json(listJson());
    }

    /**
     * The filename a request carries: {@code ?name=} first, then a
     * {@code download/<file>} / {@code delete/<file>} path suffix,
     * then a JSON body's {@code "name"} field or a bare body.
     */
    private static String nameOf(Request request) {
        String name = request.param("name");
        if (name != null && !name.isEmpty()) {
            return name;
        }
        String path = request.path() == null ? "" : request.path();
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        String[] segments = path.split("/");
        // .../download/<file>: the segment after the action. A bare
        // "download" with nothing after it has no name here.
        for (int i = 0; i + 1 < segments.length; i++) {
            if ("download".equals(segments[i])
                    || "delete".equals(segments[i])) {
                if (!segments[i + 1].isEmpty()) {
                    return segments[i + 1];
                }
            }
        }
        String body = request.body();
        if (body == null) {
            return null;
        }
        String trimmed = body.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (!trimmed.startsWith("{")) {
            return trimmed;
        }
        int at = trimmed.indexOf("\"name\"");
        if (at < 0) {
            return null;
        }
        int colon = trimmed.indexOf(':', at + 6);
        int open = colon < 0 ? -1 : trimmed.indexOf('"', colon);
        if (open < 0) {
            return null;
        }
        StringBuilder value = new StringBuilder();
        for (int i = open + 1; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '\\' && i + 1 < trimmed.length()) {
                value.append(trimmed.charAt(++i));
            } else if (c == '"') {
                return value.length() == 0 ? null : value.toString();
            } else {
                value.append(c);
            }
        }
        return null;
    }

    /**
     * The action segment of the path ({@code data}/{@code download}/
     * {@code delete}/...), lower-cased; "" for the page root. Unlike
     * the other pages this is not simply the last segment, because
     * {@code download/<file>} carries the filename after it.
     */
    private static String route(Request request) {
        if (request == null || request.path() == null) {
            return "";
        }
        String path = request.path();
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        for (String segment : path.split("/")) {
            String lower = segment.toLowerCase(Locale.ROOT);
            if ("data".equals(lower) || "list".equals(lower)
                    || "download".equals(lower) || "delete".equals(lower)) {
                return lower;
            }
        }
        // Unknown single segment (or the root): hand it back so the
        // caller 404s anything that is not empty/data/list.
        String trimmed = path.replaceAll("^/+", "").replaceAll("/+$", "");
        int slash = trimmed.lastIndexOf('/');
        String last = (slash >= 0 ? trimmed.substring(slash + 1) : trimmed)
                .toLowerCase(Locale.ROOT);
        // A full /api/logger root path is the list route too.
        return "logger".equals(last) ? "" : last;
    }

    /** Percent-encodes a filename for a download URL query value. */
    private static String urlEncode(String value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            boolean safe = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-'
                    || c == '_' || c == '~';
            if (safe) {
                out.append(c);
            } else {
                out.append('%');
                out.append(Character.toUpperCase(
                        Character.forDigit((b >> 4) & 0xF, 16)));
                out.append(Character.toUpperCase(
                        Character.forDigit(b & 0xF, 16)));
            }
        }
        return out.toString();
    }

    /** Decodes {@code %XX} escapes; leaves {@code +} alone (filenames). */
    private static String percentDecode(String value) {
        if (value.indexOf('%') < 0) {
            return value;
        }
        java.io.ByteArrayOutputStream bytes =
                new java.io.ByteArrayOutputStream(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%' && i + 2 < value.length()) {
                int hi = Character.digit(value.charAt(i + 1), 16);
                int lo = Character.digit(value.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi << 4) + lo);
                    i += 2;
                    continue;
                }
            }
            byte[] encoded = String.valueOf(c)
                    .getBytes(StandardCharsets.UTF_8);
            bytes.write(encoded, 0, encoded.length);
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String quoted(String value) {
        return Json.quote(value == null ? "" : value);
    }
}
