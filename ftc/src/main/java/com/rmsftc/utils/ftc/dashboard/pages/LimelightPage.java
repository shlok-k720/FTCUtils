package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.logger.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sample camera page: a Limelight's MJPEG feed, proxied through
 * the dashboard.
 *
 * <p>The Limelight serves its camera stream as MJPEG on port
 * <b>5800</b> ({@code http://<limelight-ip>:5800/}). On an FTC
 * robot the Limelight is usually on the Control Hub's USB
 * ethernet link at {@code 172.29.0.1} — the default here — which
 * a laptop browser often cannot reach directly, so the dashboard
 * fetches the stream on the robot and relays it to the browser
 * at {@code /api/page/limelight/stream}. (5801/5807 are the
 * Limelight's other services; the video stream is 5800.)
 *
 * <pre>{@code
 * dashboard.addPage(new LimelightPage());
 * // or, if yours is elsewhere:
 * dashboard.addPage(new LimelightPage("172.29.0.1", 5800, "/"));
 * // two Limelights: distinct ids
 * dashboard.addPage(new LimelightPage("limelight-front", "Front Limelight",
 *         "172.29.0.1", 5800, "/"));
 * }</pre>
 *
 * <p>Not in the default DriverStation (see {@link CameraPage});
 * add it standalone or as a panel. The relay passes the
 * Limelight's multipart stream through untouched, so frame rate
 * and resolution are whatever the Limelight pipeline produces.
 * There is no snapshot route for the proxy (503) — the stream
 * itself is the feed. If the Limelight is unreachable the
 * stream request fails and the page retries with backoff.
 */
public class LimelightPage extends CameraPage {

    /** Limelight MJPEG stream port. */
    public static final int DEFAULT_PORT = 5800;

    /** Usual Limelight address on the Control Hub USB link. */
    public static final String DEFAULT_HOST = "172.29.0.1";

    private final String host;
    private final int port;
    private final String path;
    private final AtomicLong bytesRelayed = new AtomicLong();
    private final AtomicLong connections = new AtomicLong();
    private volatile String lastError = "";
    /** Upstream connection opened by prepareStream, consumed by
     *  writeStream on the same request thread. */
    private final ThreadLocal<HttpURLConnection> pending =
            new ThreadLocal<HttpURLConnection>();

    /** Default Limelight at {@code 172.29.0.1:5800/}. */
    public LimelightPage() {
        this(DEFAULT_HOST, DEFAULT_PORT, "/");
    }

    public LimelightPage(String host, int port, String path) {
        this("limelight", "Limelight", host, port, path);
    }

    public LimelightPage(String id, String title,
                         String host, int port, String path) {
        super(id, title);
        this.host = requireHost(host);
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(
                    "port must be 1-65535, got " + port);
        }
        this.port = port;
        this.path = requirePath(path);
    }

    @Override
    public String description() {
        return "Limelight MJPEG feed, proxied through the dashboard.";
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public String path() {
        return path;
    }

    /** The upstream stream URL being proxied. */
    public String streamUrl() {
        // Bare IPv6 literals need brackets in a URL authority.
        String authority = host.contains(":") && !host.startsWith("[")
                ? "[" + host + "]" : host;
        return "http://" + authority + ":" + port + path;
    }

    @Override
    protected String sourceDescription() {
        return "Limelight " + streamUrl() + " (proxied)";
    }


    @Override
    protected String dataFields() {
        return "\"bytesRelayed\":" + bytesRelayed.get()
                + ",\"connections\":" + connections.get()
                + ",\"lastError\":"
                + com.rmsftc.utils.ftc.dashboard.Json.quote(lastError);
    }

    @Override
    protected String prepareStream() throws IOException {
        HttpURLConnection connection = (HttpURLConnection)
                new URL(streamUrl()).openConnection();
        connection.setConnectTimeout(3000);
        // Frames arrive continuously; 10 s of silence means the
        // Limelight went away — end the stream so the browser
        // reconnects instead of holding a dead viewer slot.
        connection.setReadTimeout(10000);
        connection.setRequestProperty("Accept",
                "multipart/x-mixed-replace, image/jpeg");
        connections.incrementAndGet();
        try {
            int status = connection.getResponseCode();
            if (status != 200) {
                lastError = "Limelight answered HTTP " + status;
                connection.disconnect();
                throw new IOException(lastError + " from " + streamUrl());
            }
        } catch (IOException e) {
            lastError = String.valueOf(e.getMessage());
            connection.disconnect();
            throw e;
        }
        lastError = "";
        pending.set(connection);
        String contentType = connection.getContentType();
        // Advertise the upstream boundary exactly as sent; the
        // relay below passes the multipart body through untouched.
        return contentType != null && contentType.contains("multipart")
                ? contentType : super.streamContentType();
    }

    @Override
    protected void writeStream(OutputStream out) throws IOException {
        HttpURLConnection connection = pending.get();
        pending.remove();
        if (connection == null) {
            throw new IOException("Limelight stream not prepared");
        }
        try {
            InputStream in = connection.getInputStream();
            byte[] buffer = new byte[16384];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                out.flush();
                bytesRelayed.addAndGet(read);
            }
        } catch (IOException e) {
            lastError = String.valueOf(e.getMessage());
            Logger.warn("UtilDashboard", "Limelight proxy " + streamUrl()
                    + " ended: " + e.getMessage());
            throw e;
        } finally {
            connection.disconnect();
        }
    }

    @Override
    protected void releaseStream() {
        // If writeStream never consumed the prepared upstream
        // connection, close it instead of leaking it.
        HttpURLConnection connection = pending.get();
        pending.remove();
        if (connection != null) connection.disconnect();
    }

    private static String requireHost(String host) {
        if (host == null) {
            throw new IllegalArgumentException("host must not be null");
        }
        String trimmed = host.trim();
        // Bare hostname / IPv4, or IPv6 (bare or [bracketed]).
        // Anything with URL punctuation (@ ? # / :) in the wrong
        // place would silently retarget or corrupt the URL.
        boolean hostname = trimmed.matches(
                "[A-Za-z0-9_]([A-Za-z0-9_-]*[A-Za-z0-9_])?"
                        + "(\\.[A-Za-z0-9_]([A-Za-z0-9_-]*[A-Za-z0-9_])?)*"
                        + "\\.?");
        boolean ipv6 = trimmed.matches("\\[[0-9A-Fa-f:.%]+\\]")
                || trimmed.matches("[0-9A-Fa-f]*:[0-9A-Fa-f:.%]*");
        if (!hostname && !ipv6) {
            throw new IllegalArgumentException(
                    "host must be a bare IP or hostname, got: " + host);
        }
        return trimmed;
    }

    private static String requirePath(String path) {
        if (path == null || path.trim().isEmpty()) return "/";
        String trimmed = path.trim();
        if (!trimmed.startsWith("/")) trimmed = "/" + trimmed;
        if (trimmed.contains(" ") || trimmed.contains("\r")
                || trimmed.contains("\n")) {
            throw new IllegalArgumentException(
                    "path must not contain spaces or line breaks: " + path);
        }
        return trimmed;
    }
}
