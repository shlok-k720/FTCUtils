package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Base class for live camera pages: an MJPEG feed in the browser.
 *
 * <p>Subclasses supply the frames — {@link LimelightPage} proxies
 * a Limelight's MJPEG stream, {@link OpenCvCameraPage} serves
 * JPEG frames your OpenCV pipeline pushes in — and this base
 * provides the page HTML (an {@code <img>} pointed at the stream,
 * with a status line and reconnect), the routes, and viewer
 * bookkeeping:
 *
 * <ul>
 *   <li>{@code GET .../<id>/stream} — MJPEG
 *       ({@code multipart/x-mixed-replace}); the {@code <img>}
 *       element plays it natively, no JavaScript decoder.</li>
 *   <li>{@code GET .../<id>/snapshot} — one JPEG frame, when the
 *       subclass has one handy (503 otherwise).</li>
 *   <li>{@code GET .../<id>/data} — JSON status (source, viewers,
 *       frame counters).</li>
 * </ul>
 *
 * <p>Camera pages are <b>not</b> in the default DriverStation:
 * a robot may have no camera, and a feed costs bandwidth/CPU
 * whether or not anyone is looking. Add one where you want it —
 * standalone ({@code dashboard.addPage(new LimelightPage())}) or
 * as a DriverStation panel:
 *
 * <pre>{@code
 * dashboard.addPage(new DriverStationPage(
 *         new OpModePage(), new TelemetryPage(), new GraphPage(),
 *         new ConfigPage(), new LogcatPage(), new GamepadPage(),
 *         new LimelightPage(), new OpenCvCameraPage()));
 * }</pre>
 *
 * Known camera panel ids ({@code limelight}, {@code opencv-camera})
 * get full-width rows under the Gamepads panel; any other id
 * flows in below the grid like any custom panel. Two cameras of
 * the same kind need distinct ids — use the
 * {@code (id, title, ...)} constructors.
 *
 * <p>Viewers are capped ({@link #maxViewers(int)}, default
 * {@value #DEFAULT_MAX_VIEWERS}): each viewer holds a server
 * connection thread for as long as it watches.
 */
public abstract class CameraPage extends Page {

    /** Default cap on simultaneous stream viewers. */
    public static final int DEFAULT_MAX_VIEWERS = 4;

    /** MJPEG multipart boundary used by frame-serving subclasses. */
    protected static final String BOUNDARY = "utildashframe";

    private final String id;
    private final String title;
    private final AtomicInteger viewers = new AtomicInteger();
    private volatile int maxViewers = DEFAULT_MAX_VIEWERS;

    protected CameraPage(String id, String title) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("camera page id must not be empty");
        }
        this.id = id.trim();
        this.title = title == null || title.trim().isEmpty()
                ? this.id : title.trim();
    }

    @Override
    public final String id() {
        return id;
    }

    @Override
    public final String title() {
        return title;
    }

    @Override
    public int order() {
        return 40;
    }

    /** Cap simultaneous stream viewers (at least 1). */
    public CameraPage maxViewers(int max) {
        this.maxViewers = Math.max(1, max);
        return this;
    }

    public int maxViewers() {
        return maxViewers;
    }

    /** Browsers currently watching the stream. */
    public int viewers() {
        return viewers.get();
    }

    /** One-line source description for the status line / data JSON,
     *  e.g. {@code "Limelight http://172.29.0.1:5800/"}. */
    protected abstract String sourceDescription();

    /**
     * Writes the MJPEG stream body until the client disconnects
     * (writes throw {@link IOException}) or the source ends.
     * Runs on the connection thread. {@code contentType} is the
     * value the subclass wants advertised — return it from
     * {@link #streamContentType()}; most subclasses use the
     * default boundary and {@link #writeFrame}.
     */
    protected abstract void writeStream(OutputStream out) throws IOException;

    /** Content-Type for {@code /stream}. */
    protected String streamContentType() {
        return "multipart/x-mixed-replace; boundary=" + BOUNDARY;
    }

    /**
     * Called on the request thread before stream headers are
     * sent; return the Content-Type to advertise. Override to
     * connect to an upstream source first (so its real multipart
     * boundary is advertised, and an unreachable source becomes
     * a clean 503 instead of a broken stream). Throw
     * {@link IOException} to refuse the stream.
     */
    protected String prepareStream() throws IOException {
        return streamContentType();
    }

    /**
     * Cleanup hook run after the stream writer finishes (or
     * fails), for subclasses that opened something in
     * {@link #prepareStream()} that {@link #writeStream} may
     * not have consumed. Default: nothing.
     */
    protected void releaseStream() {
    }

    /** Latest single JPEG frame, or {@code null} if none. */
    protected byte[] snapshotJpeg() {
        return null;
    }

    /** Extra fields for the {@code /data} JSON (already-encoded
     *  {@code "key":value} pairs, comma-joined), or {@code ""}. */
    protected String dataFields() {
        return "";
    }

    /** Writes one MJPEG part (JPEG frame) and flushes. */
    protected static void writeFrame(OutputStream out, byte[] jpeg)
            throws IOException {
        String head = "--" + BOUNDARY + "\r\n"
                + "Content-Type: image/jpeg\r\n"
                + "Content-Length: " + jpeg.length + "\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(jpeg);
        out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    public String dataJson() {
        Json.Builder json = Json.obj()
                .put("id", id)
                .put("title", title)
                .put("source", sourceDescription())
                .put("viewers", viewers())
                .put("maxViewers", maxViewers);
        String extra = dataFields();
        String base = json.build();
        if (extra == null || extra.isEmpty()) return base;
        return base.substring(0, base.length() - 1) + "," + extra + "}";
    }

    @Override
    public Response onApi(Request request) {
        String route = route(request);
        if (!"GET".equalsIgnoreCase(request.method())
                && !"HEAD".equalsIgnoreCase(request.method())) {
            return Response.notFound();
        }
        if (route.isEmpty() || "data".equals(route)) {
            return Response.json(dataJson());
        }
        if ("snapshot".equals(route)) {
            byte[] jpeg = snapshotJpeg();
            if (jpeg == null || jpeg.length == 0) {
                return Response.error(503, "no frame available yet");
            }
            return Response.bytes(200, "image/jpeg", jpeg)
                    .header("Cache-Control", "no-store");
        }
        if ("stream".equals(route)) {
            if ("HEAD".equalsIgnoreCase(request.method())) {
                // Headers only: never prepare (for a proxy that
                // would open an upstream connection nobody then
                // reads or closes) and never take a viewer slot.
                return Response.stream(streamContentType(), out -> {
                }).header("Cache-Control", "no-store");
            }
            // Reserve the viewer slot atomically up front:
            // checking here and incrementing later in the writer
            // let concurrent requests all pass the cap.
            while (true) {
                int current = viewers.get();
                if (current >= maxViewers) {
                    return Response.error(503,
                            "too many camera viewers (max "
                                    + maxViewers + ")");
                }
                if (viewers.compareAndSet(current, current + 1)) break;
            }
            final String contentType;
            try {
                contentType = prepareStream();
            } catch (IOException e) {
                viewers.decrementAndGet();
                return Response.error(503,
                        "camera stream unavailable: " + e.getMessage());
            } catch (RuntimeException e) {
                viewers.decrementAndGet();
                throw e;
            }
            return Response.stream(contentType, out -> {
                try {
                    writeStream(out);
                } finally {
                    viewers.decrementAndGet();
                    releaseStream();
                }
            }).header("Cache-Control", "no-store");
        }
        return Response.notFound();
    }

    /**
     * The feed viewer fragment. The inline script resolves the
     * stream URL through the dashboard's {@code panelBase(id)}
     * when present (so the same page works standalone and as a
     * group panel), and reconnects with backoff when the stream
     * drops (camera reboot, pipeline restart, …).
     */
    @Override
    public String html() {
        String safeId = id.replaceAll("[^A-Za-z0-9_-]", "-");
        return "<div class=\"card camera-card\" id=\"cam-" + safeId + "\">"
                + "<div class=\"toolbar\"><span class=\"muted\" id=\"cam-"
                + safeId + "-status\">Connecting…</span>"
                + "<span class=\"spacer\"></span>"
                + "<button type=\"button\" class=\"btn btn-sm\" id=\"cam-"
                + safeId + "-reconnect\">Reconnect</button></div>"
                + "<img id=\"cam-" + safeId + "-img\" alt=\""
                + escapeHtml(title) + " feed\" "
                + "style=\"width:100%;height:auto;display:block;"
                + "background:#0b1220;border-radius:8px;min-height:180px;"
                + "object-fit:contain\">"
                + "<p class=\"muted\">" + escapeHtml(sourceDescription())
                + "</p></div>"
                + "<script>(function(){"
                + "var id=" + Json.quote(id) + ";"
                + "var img=document.getElementById('cam-" + safeId + "-img');"
                + "var status=document.getElementById('cam-" + safeId
                + "-status');"
                + "var btn=document.getElementById('cam-" + safeId
                + "-reconnect');"
                + "if(!img)return;"
                + "var base=(typeof panelBase==='function')"
                + "?panelBase(id):'/api/page/'+id;"
                + "var attempt=0,timer=null;"
                + "function connect(){"
                + "attempt++;"
                + "status.textContent='Connecting (attempt '+attempt+')…';"
                + "img.src=base+'/stream?t='+Date.now();"
                + "}"
                + "img.onload=function(){attempt=0;"
                + "status.textContent='Live';};"
                + "img.onerror=function(){"
                + "status.textContent='Stream unavailable — retrying…';"
                + "if(timer)clearTimeout(timer);"
                + "timer=setTimeout(function(){"
                + "if(document.body.contains(img))connect();"
                + "},Math.min(10000,1000*Math.pow(2,Math.min(attempt,3))));"
                + "};"
                + "if(btn)btn.addEventListener('click',connect);"
                + "connect();"
                + "})();</script>";
    }

    private static String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** Last path segment, lower-cased; "" for the page root. */
    private String route(Request request) {
        if (request == null || request.path() == null) return "";
        String path = request.path();
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        while (path.startsWith("/")) path = path.substring(1);
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        int slash = path.lastIndexOf('/');
        if (slash >= 0) path = path.substring(slash + 1);
        String route = path.toLowerCase(Locale.ROOT);
        return id.equals(route) ? "" : route;
    }
}
