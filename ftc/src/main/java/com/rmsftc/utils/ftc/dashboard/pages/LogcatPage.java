package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;
import com.rmsftc.utils.logger.LogLevel;
import com.rmsftc.utils.logger.LogSystem;
import com.rmsftc.utils.logger.LogType;
import com.rmsftc.utils.logger.Logger;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * A DriverStation panel (also usable as a standalone page if
 * added directly; by default it only appears inside
 * {@link DriverStationPage}).
 *
 * A scrolling log view fed by the core {@link Logger} bus: it
 * registers a {@link Logger.TypedSink} that buffers the most
 * recent lines (the same events telemetry/logcat/file sinks
 * receive, so {@link LogType} filtering applies). Lines are
 * rendered {@code [LEVEL] caption: data}, with the type shown for
 * non-UTILITY events. Rendered by the web UI itself (built-in
 * page type), so {@link #html()} stays empty.
 *
 * <p>The sink attaches when the page is constructed, so buffering
 * covers everything from then on. The dashboard calls
 * {@link #onDetach()} when the page is removed or replaced, which
 * detaches the sink; {@link #onAttach()} re-attaches (API calls lazily attach only if never detached; an explicit
 * detach is final until {@link #onAttach()} is called again).
 *
 * <p>API:
 * <ul>
 *   <li>{@code GET /api/page/driverstation/logcat/data} —
 *       {@code {"lines":[...],"source":"buffer"}} from the buffer.
 *       With {@code ?source=logcat} it instead shells out to
 *       {@code logcat -d -t 200}, which also catches Android/runtime
 *       lines the Logger bus never saw, and answers
 *       {@code "source":"logcat"} — including when the device log is
 *       genuinely empty ({@code "lines":[]}). Only when logcat is
 *       unavailable (no binary, no permission, timeout, non-zero
 *       exit) does it fall back to the buffer, marked
 *       {@code "source":"buffer"}, so empty and unavailable are
 *       distinguishable.</li>
 *   <li>{@code POST /api/page/driverstation/logcat/clear} — empties the buffer.</li>
 * </ul>
 * The WebSocket message {@code "clear"} does the same as the POST.
 * Each new line is also pushed live as a {@code "logcat"} WebSocket
 * message ({@code {"lines":["..."]}}) once the page is attached to a
 * dashboard, so the browser view streams instead of only polling;
 * the poll remains as the resync path after a reconnect.
 */
public class LogcatPage extends Page {

    /** Default buffer size: the last 500 delivered log events. */
    public static final int DEFAULT_CAPACITY = 500;

    private final int capacity;
    private final Deque<String> lines = new ArrayDeque<>();
    private LogSystem sink;
    private boolean detached;

    public LogcatPage() {
        this(DEFAULT_CAPACITY);
    }

    public LogcatPage(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity <= 0");
        }
        this.capacity = capacity;
        onAttach();
    }

    @Override
    public String id() {
        return "logcat";
    }

    @Override
    public String title() {
        return "Logcat";
    }

    @Override
    public String description() {
        return "Recent Logger events, live in the browser.";
    }

    @Override
    public int order() {
        return 50;
    }

    /** Starts buffering Logger events. Idempotent. */
    @Override
    public synchronized void onAttach() {
        detached = false;
        if (sink != null) {
            return;
        }
        sink = Logger.attachSink(new Logger.TypedSink() {
            @Override
            public void log(LogType type, LogLevel level,
                            String caption, String data) {
                addLine(format(type, level, caption, data));
            }
        });
    }

    /** Stops buffering and detaches the sink. Idempotent. */
    @Override
    public synchronized void onDetach() {
        detached = true;
        if (sink != null) {
            Logger.removeLogger(sink);
            sink = null;
        }
    }

    @Override
    public Response onApi(Request request) {
        synchronized (this) {
            if (!detached && sink == null) onAttach();
        }
        String route = route(request);
        if (route.isEmpty() || "data".equals(route)) {
            if ("logcat".equals(request.queryParam("source"))) {
                List<String> device = deviceLogcatLines();
                if (device != null) {
                    // Ran successfully, even if it printed nothing:
                    // an empty device log is not "unavailable".
                    return Response.json(linesJson(device, "logcat"));
                }
                // Unavailable: no logcat binary, no permission,
                // timeout, or not Android at all (unit tests).
                // Fall through to the buffer, marked as such.
            }
            return Response.json(linesJson(snapshot(), "buffer"));
        }
        if ("clear".equals(route)
                && "POST".equalsIgnoreCase(request.method())) {
            clear();
            return Response.json(linesJson(snapshot(), "buffer"));
        }
        return Response.notFound();
    }

    @Override
    public void onMessage(String message) {
        if (message != null && "clear".equals(message.trim())) {
            clear();
        }
    }

    /** Empties the buffered lines. */
    public void clear() {
        synchronized (lines) {
            lines.clear();
        }
    }

    /** A copy of the buffered lines, oldest first. */
    public List<String> snapshot() {
        synchronized (lines) {
            return new ArrayList<>(lines);
        }
    }

    private void addLine(String line) {
        synchronized (lines) {
            lines.addLast(line);
            while (lines.size() > capacity) {
                lines.removeFirst();
            }
        }
        // Stream to browsers. Broadcast is non-blocking (bounded
        // per-client queues), so logging never stalls on a slow tab.
        try {
            if (context() != null) {
                context().broadcast("logcat",
                        "{\"lines\":[" + Json.quote(line) + "]}");
            }
        } catch (RuntimeException ignored) {
            // A dashboard hiccup must not break the Logger bus.
        }
    }

    private static String format(LogType type, LogLevel level,
                                 String caption, String data) {
        if (type == null) type = LogType.UTILITY;
        if (level == null) level = LogLevel.INFO;
        if (caption == null) caption = "";
        if (data == null) data = "";
        String prefix = type == LogType.UTILITY
                ? "[" + level + "] "
                : "[" + level + " " + type.label() + "] ";
        return prefix + caption + ": " + data;
    }

    private static String linesJson(List<String> lines, String source) {
        StringBuilder json = new StringBuilder("{\"lines\":[");
        boolean first = true;
        for (String line : lines) {
            if (!first) {
                json.append(',');
            }
            first = false;
            json.append(Json.quote(line));
        }
        return json.append("],\"source\":").append(Json.quote(source))
                .append('}').toString();
    }

    /** How long the device logcat dump may take before it is killed. */
    static final long DEVICE_LOGCAT_TIMEOUT_MS = 2000;

    /**
     * The last 200 device logcat lines via {@code logcat -d -t 200}.
     * An empty list means logcat ran and printed nothing; null means
     * it is unavailable (no binary, permission, timeout, non-zero
     * exit). Never throws into the request handler.
     */
    private static List<String> deviceLogcatLines() {
        return runDeviceLogcat(
                new String[] {"logcat", "-d", "-t", "200"},
                DEVICE_LOGCAT_TIMEOUT_MS);
    }

    /**
     * Runs {@code command} collecting up to 200 stdout lines.
     * Package-private with the command/timeout as parameters so tests
     * can drive it with a stand-in process.
     *
     * <p>Both stdout and stderr are drained on daemon threads (an
     * undrained stderr pipe fills up and deadlocks the child), the
     * wait is bounded by {@code timeoutMs} after which the process
     * is destroyed, and an interrupt restores the thread's interrupt
     * flag before returning null.
     *
     * @return stdout lines (possibly empty) on exit code 0, or null
     *         when unavailable / timed out / interrupted / non-zero
     */
    static List<String> runDeviceLogcat(String[] command, long timeoutMs) {
        Process process;
        try {
            process = Runtime.getRuntime().exec(command);
        } catch (IOException | RuntimeException e) {
            return null;
        }
        final List<String> out = new ArrayList<>();
        Thread stdoutDrainer = drainer(process.getInputStream(), out, 200);
        // stderr is drained and discarded: it must not block the
        // child, and its text is not device log lines.
        Thread stderrDrainer = drainer(process.getErrorStream(), null, 0);
        stdoutDrainer.start();
        stderrDrainer.start();
        try {
            long deadline = System.nanoTime()
                    + Math.max(0, timeoutMs) * 1000000L;
            while (true) {
                try {
                    int exit = process.exitValue();
                    // Let the drainers finish reading what is left in
                    // the pipes; bounded so a stuck pipe cannot hang
                    // the request either.
                    stdoutDrainer.join(500);
                    stderrDrainer.join(100);
                    if (exit != 0) return null;
                    synchronized (out) {
                        return new ArrayList<>(out);
                    }
                } catch (IllegalThreadStateException stillRunning) {
                    if (System.nanoTime() >= deadline) {
                        process.destroy();
                        try { Thread.sleep(50); } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                        }
                        if (process.isAlive()) process.destroyForcibly();
                        return null;
                    }
                    Thread.sleep(10);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroy();
            return null;
        } finally {
            // No-op once exited; kills the child on every other path
            // so no logcat process is ever left behind.
            process.destroy();
        }
    }

    /**
     * Daemon thread reading {@code stream} to EOF. Keeps the first
     * {@code keep} lines in {@code sink} (when non-null) and discards
     * the rest, so the child never blocks on a full pipe.
     */
    private static Thread drainer(final InputStream stream,
                                  final List<String> sink,
                                  final int keep) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (sink != null) {
                            synchronized (sink) {
                                if (sink.size() < keep) sink.add(line);
                            }
                        }
                    }
                } catch (IOException ignored) {
                    // Pipe closed under us (destroy): nothing more to read.
                }
            }
        }, "util-dashboard-logcat-drain");
        thread.setDaemon(true);
        return thread;
    }

    /** Last path segment, lower-cased; "" for the page root. */
    private static String route(Request request) {
        if (request == null || request.path() == null) {
            return "";
        }
        String path = request.path();
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        int slash = path.lastIndexOf('/');
        if (slash >= 0) {
            path = path.substring(slash + 1);
        }
        String route = path.toLowerCase(Locale.ROOT);
        // A full /api/page/driverstation/logcat root path is the data route too.
        return "logcat".equals(route) ? "" : route;
    }
}
