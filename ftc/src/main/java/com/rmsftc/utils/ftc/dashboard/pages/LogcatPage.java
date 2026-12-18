package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;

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
 * <p>A scrolling view of the actual Android logcat stream: a
 * reader thread runs {@code logcat -v threadtime -T <capacity>}
 * (the last {@code capacity} lines, then live) and buffers what
 * it prints — every tag and process Android permits this app to
 * see. That includes the FTC SDK, RobotCore, {@code System.out},
 * crashes, and FTCUtils {@code Logger} lines that reach logcat
 * through {@code LogSinks.logcat()} / {@code android.util.Log},
 * not just Logger-bus events. Android restricts an app to its
 * own uid's logs (other apps' lines need the signature-level
 * READ_LOGS permission), so "all tags/processes" means all of
 * this app's, which on the Robot Controller is the robot code
 * plus the SDK.
 *
 * <p>The reader starts when the page is constructed, so the
 * buffer covers everything from then on (plus the replayed
 * tail). If the logcat process exits (logd restart, permission
 * change) it is restarted with backoff while the page stays
 * attached; if there is no logcat binary at all (desktop JVM,
 * unit tests) the panel reports {@code "source":"unavailable"}
 * and keeps retrying slowly instead of spinning. The dashboard
 * calls {@link #onDetach()} when the page is removed or
 * replaced, which kills the process; {@link #onAttach()}
 * restarts it (API calls lazily attach only if never detached;
 * an explicit detach is final until {@link #onAttach()} is
 * called again).
 *
 * <p>API:
 * <ul>
 *   <li>{@code GET /api/page/driverstation/logcat/data} —
 *       {@code {"lines":[...],"source":"logcat"}} from the
 *       buffer, or {@code "source":"unavailable"} when logcat
 *       could not be started.</li>
 *   <li>{@code POST /api/page/driverstation/logcat/clear} —
 *       empties the buffer (the device log itself is untouched;
 *       new lines keep streaming in).</li>
 * </ul>
 * The WebSocket message {@code "clear"} does the same as the POST.
 * Each new line is also pushed live as a {@code "logcat"} WebSocket
 * message ({@code {"lines":["..."]}}) once the page is attached to a
 * dashboard, so the browser view streams instead of only polling;
 * the poll remains as the resync path after a reconnect.
 * Rendered by the web UI itself (built-in page type), so
 * {@link #html()} stays empty.
 */
public class LogcatPage extends Page {

    /** Default buffer size: the last 1000 logcat lines. */
    public static final int DEFAULT_CAPACITY = 1000;

    /** Lines longer than this are truncated before buffering. */
    private static final int MAX_LINE_CHARS = 4000;

    private final int capacity;
    private final String[] command;
    private final Deque<String> lines = new ArrayDeque<>();

    private Thread reader;
    private volatile Process process;
    private volatile boolean detached;
    private volatile boolean connected;

    public LogcatPage() {
        this(DEFAULT_CAPACITY);
    }

    public LogcatPage(int capacity) {
        this(capacity, defaultCommand(capacity));
    }

    /**
     * A logcat panel reading from a custom command instead of the
     * device {@code logcat} — for the desktop simulator and tests,
     * which feed it a stand-in process printing threadtime-shaped
     * lines. The command is restarted with backoff whenever it
     * exits while the page is attached.
     */
    public LogcatPage(int capacity, String... command) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity <= 0");
        }
        if (command == null || command.length == 0
                || command[0] == null || command[0].isEmpty()) {
            throw new IllegalArgumentException("empty logcat command");
        }
        this.capacity = capacity;
        this.command = command.clone();
        onAttach();
    }

    private static String[] defaultCommand(int capacity) {
        // -T replays the last <capacity> lines, then streams live
        // (unlike -t, it does not imply -d/dump-and-exit). No pid
        // or tag filter: show everything Android permits.
        return new String[] {"logcat", "-v", "threadtime",
                "-T", String.valueOf(Math.max(1, capacity))};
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
        return "Android logcat (all tags), live in the browser.";
    }

    @Override
    public int order() {
        return 50;
    }

    /** Starts the logcat reader thread. Idempotent. */
    @Override
    public synchronized void onAttach() {
        detached = false;
        if (reader != null && reader.isAlive()) {
            return;
        }
        reader = new Thread(new Runnable() {
            @Override
            public void run() {
                readLoop();
            }
        }, "util-dashboard-logcat");
        reader.setDaemon(true);
        reader.start();
    }

    /** Stops the reader and kills the logcat process. Idempotent. */
    @Override
    public synchronized void onDetach() {
        detached = true;
        Process running = process;
        if (running != null) {
            running.destroy();
        }
        Thread thread = reader;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public Response onApi(Request request) {
        synchronized (this) {
            if (!detached && (reader == null || !reader.isAlive())) {
                onAttach();
            }
        }
        String route = route(request);
        if (route.isEmpty() || "data".equals(route)) {
            return Response.json(linesJson(snapshot(), source()));
        }
        if ("clear".equals(route)
                && "POST".equalsIgnoreCase(request.method())) {
            clear();
            return Response.json(linesJson(snapshot(), source()));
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

    /** True while a logcat process is currently running. */
    public boolean isConnected() {
        return connected;
    }

    private String source() {
        // Current state, not ever-connected: a logcat process
        // that died for good must stop reporting "logcat".
        return connected ? "logcat" : "unavailable";
    }

    /**
     * Runs the logcat command, buffering stdout lines until
     * detached. Restarts with backoff (1s doubling to 30s, reset
     * by any received line) when the process exits or cannot be
     * started, so a logd restart recovers on its own and a
     * missing binary (desktop) retries slowly instead of spinning.
     */
    private void readLoop() {
        long backoffMs = 1000;
        while (!detached) {
            Process started = null;
            try {
                started = Runtime.getRuntime().exec(command);
                process = started;
                connected = true;
                drainStderr(started.getErrorStream());
                BufferedReader in = new BufferedReader(
                        new InputStreamReader(started.getInputStream(),
                                StandardCharsets.UTF_8));
                String line;
                while (!detached && (line = in.readLine()) != null) {
                    backoffMs = 1000;
                    if (line.startsWith("--------- beginning of")) {
                        continue;
                    }
                    addLine(line.length() > MAX_LINE_CHARS
                            ? line.substring(0, MAX_LINE_CHARS) + "…"
                            : line);
                }
            } catch (IOException | RuntimeException e) {
                // No logcat binary / no permission / not Android.
            } finally {
                connected = false;
                if (started != null) {
                    started.destroy();
                    if (process == started) {
                        process = null;
                    }
                }
            }
            if (detached) {
                break;
            }
            try {
                Thread.sleep(backoffMs);
            } catch (InterruptedException e) {
                // onDetach interrupts; the loop condition decides.
                if (detached) {
                    break;
                }
            }
            backoffMs = Math.min(backoffMs * 2, 30000);
        }
    }

    /** Discards stderr so a chatty child never blocks on its pipe. */
    private static void drainStderr(final InputStream stream) {
        Thread drainer = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] buffer = new byte[4096];
                    while (stream.read(buffer) >= 0) {
                        // discard
                    }
                } catch (IOException ignored) {
                    // Pipe closed under us (destroy).
                }
            }
        }, "util-dashboard-logcat-stderr");
        drainer.setDaemon(true);
        drainer.start();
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
            // A dashboard hiccup must not kill the reader thread.
        }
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
