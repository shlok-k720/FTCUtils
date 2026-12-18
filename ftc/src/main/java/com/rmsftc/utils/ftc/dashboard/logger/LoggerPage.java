package com.rmsftc.utils.ftc.dashboard.logger;

import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;
import com.rmsftc.utils.logger.FileLogSystem;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.Objects;

/**
 * View, download, and delete log files from the browser — the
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
 *   <li>{@code GET /api/page/logger/view?name=<file>} — one chunk of the
 *       file's text for the in-page viewer, as
 *       {@code {"name":...,"size":...,"modified":...,"start":...,
 *       "end":...,"eof":...,"reset":...,"text":...}} where
 *       {@code start}/{@code end} are byte offsets. With no range
 *       params it returns the <em>tail</em> (last
 *       {@value #DEFAULT_VIEW_BYTES} bytes, aligned to a line start) so
 *       opening a huge log is cheap; {@code offset=<byte>} reads
 *       forward from there (live follow / paging),
 *       {@code before=<byte>} reads the chunk ending there (load
 *       earlier), and {@code limit=<bytes>} sizes the chunk (capped at
 *       {@value #MAX_VIEW_BYTES}). {@code reset} is true when
 *       {@code offset} is past the current end — the file was rotated
 *       or truncated under the viewer, which should start over from
 *       the tail.</li>
 * </ul>
 */
public class LoggerPage extends Page {

    /** Bytes of tail returned by a bare {@code view} request. */
    public static final int DEFAULT_VIEW_BYTES = 256 * 1024;

    /** Hard cap on one {@code view} chunk, however large the limit asked. */
    public static final int MAX_VIEW_BYTES = 512 * 1024;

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
        return "View, download, and delete log files from the robot.";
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
        if ("view".equals(route)
                && ("GET".equalsIgnoreCase(request.method())
                        || "HEAD".equalsIgnoreCase(request.method()))) {
            return view(request);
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
            File canonicalDir;
            try {
                canonicalDir = directory.getCanonicalFile();
            } catch (IOException e) {
                canonicalDir = null;
            }
            boolean first = true;
            for (File file : files) {
                if (!file.isFile()) {
                    continue;
                }
                // Do not list what resolveFile would refuse to
                // serve (symlinks escaping the directory).
                try {
                    if (canonicalDir == null || !canonicalDir.equals(
                            file.getCanonicalFile().getParentFile())) {
                        continue;
                    }
                } catch (IOException e) {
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
        // Exact name, no trimming and no second URL-decode:
        // either could resolve to a different file than the one
        // named (" a.log " -> a.log, %41.log -> A.log). A name
        // merely containing ".." (a..b.log) is fine — separator
        // rejection plus the canonical-parent check below is
        // what actually prevents traversal.
        String decoded = name;
        if (decoded.isEmpty() || ".".equals(decoded)
                || "..".equals(decoded)
                || decoded.indexOf('/') >= 0
                || decoded.indexOf('\\') >= 0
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

    /**
     * One chunk of a log file for the in-page viewer. Never returns
     * more than {@link #MAX_VIEW_BYTES} bytes, so a multi-megabyte
     * session log cannot blow up the robot or the browser tab; the
     * viewer pages/follows with {@code offset}/{@code before}.
     */
    private Response view(Request request) {
        File file = resolveFile(nameOf(request));
        if (file == null || !file.isFile()) {
            return Response.notFound();
        }
        long limit = clampLimit(parseLong(request.param("limit"),
                DEFAULT_VIEW_BYTES));
        long size = file.length();
        long start;
        long end;
        boolean reset = false;
        String offsetParam = request.param("offset");
        String beforeParam = request.param("before");
        if (offsetParam != null) {
            // Forward read (follow): from offset, up to limit bytes.
            start = Math.max(0, parseLong(offsetParam, 0));
            if (start > size) {
                // Rotated/truncated under the viewer.
                reset = true;
                start = size;
            }
            end = Math.min(size, start + limit);
        } else if (beforeParam != null) {
            // Backward read (load earlier): chunk ending at before,
            // starting at a line boundary when one is in reach.
            end = Math.max(0, Math.min(size, parseLong(beforeParam, size)));
            start = Math.max(0, end - limit);
        } else {
            // Bare view: the tail, so the newest lines show first.
            end = size;
            start = Math.max(0, size - limit);
        }
        byte[] bytes;
        try {
            bytes = readRange(file, start, end);
        } catch (IOException e) {
            return Response.error(500,
                    "Could not read " + file.getName());
        }
        // The file may have grown/shrunk between length() and the
        // read; report the offsets actually served.
        end = start + bytes.length;
        int skip = 0;
        if (start > 0 && offsetParam == null) {
            // Tail/backward chunk began mid-line (or mid-UTF-8
            // sequence): drop through the first newline so the
            // viewer never shows a torn first line. Forward reads
            // must stay byte-exact for follow concatenation.
            while (skip < bytes.length && bytes[skip] != '\n') {
                skip++;
            }
            if (skip < bytes.length) {
                skip++; // past the newline itself
            } else {
                skip = 0; // one giant line: show it rather than nothing
            }
            start += skip;
        }
        String text = new String(bytes, skip, bytes.length - skip,
                StandardCharsets.UTF_8);
        // Binary junk / NULs render as replacement chars / controls
        // in the browser; normalize NUL so JSON and the DOM stay sane.
        if (text.indexOf('\0') >= 0) {
            text = text.replace('\0', '\uFFFD');
        }
        String json = "{\"name\":" + quoted(file.getName())
                + ",\"size\":" + size
                + ",\"modified\":" + file.lastModified()
                + ",\"start\":" + start
                + ",\"end\":" + end
                + ",\"eof\":" + (end >= size)
                + ",\"reset\":" + reset
                + ",\"text\":" + quoted(text)
                + "}";
        return Response.json(json);
    }

    private static byte[] readRange(File file, long start, long end)
            throws IOException {
        int length = (int) Math.max(0, end - start);
        byte[] bytes = new byte[length];
        if (length == 0) {
            return bytes;
        }
        RandomAccessFile raf = new RandomAccessFile(file, "r");
        try {
            raf.seek(start);
            int read = 0;
            while (read < length) {
                int n = raf.read(bytes, read, length - read);
                if (n < 0) {
                    break; // shrank under us; serve what we got
                }
                read += n;
            }
            if (read < length) {
                byte[] trimmed = new byte[read];
                System.arraycopy(bytes, 0, trimmed, 0, read);
                return trimmed;
            }
            return bytes;
        } finally {
            raf.close();
        }
    }

    private static long clampLimit(long limit) {
        if (limit <= 0) {
            return DEFAULT_VIEW_BYTES;
        }
        return Math.min(limit, MAX_VIEW_BYTES);
    }

    private static long parseLong(String value, long fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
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
            return Response.error(500, "Could not delete " + file.getName());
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
        String[] rest = restSegments(request.path() == null ? "" : request.path());
        if (rest.length == 2 && ("download".equalsIgnoreCase(rest[0])
                || "delete".equalsIgnoreCase(rest[0])
                || "view".equalsIgnoreCase(rest[0]))) {
            return rest[1];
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
        String jsonName = Json.getString(trimmed, "name", null);
        return jsonName == null || jsonName.isEmpty() ? null : jsonName;
    }

    private static String route(Request request) {
        if (request == null || request.path() == null) {
            return "";
        }
        String[] rest = restSegments(request.path());
        if (rest.length == 0) {
            return "";
        }
        String action = rest[0].toLowerCase(Locale.ROOT);
        boolean known = "data".equals(action) || "list".equals(action)
                || "download".equals(action) || "delete".equals(action)
                || "view".equals(action);
        if (!known) {
            return action; // caller 404s
        }
        int max = ("download".equals(action) || "delete".equals(action)
                || "view".equals(action)) ? 2 : 1;
        return rest.length <= max ? action : "bogus";
    }

    /** Segments after the "logger" page segment (or all segments). */
    private static String[] restSegments(String path) {
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        java.util.List<String> segs = new java.util.ArrayList<>();
        for (String seg : path.split("/")) {
            if (!seg.isEmpty()) segs.add(seg);
        }
        int at = segs.lastIndexOf("logger");
        java.util.List<String> rest = at >= 0 ? segs.subList(at + 1, segs.size()) : segs;
        return rest.toArray(new String[0]);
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


    private static String quoted(String value) {
        return Json.quote(value == null ? "" : value);
    }
}
