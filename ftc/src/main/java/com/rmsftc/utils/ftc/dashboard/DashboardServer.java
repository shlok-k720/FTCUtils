package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.logger.Logger;

import java.io.BufferedInputStream;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Plain-socket HTTP + WebSocket server for the dashboard. No dependencies:
 * HTTP/1.1 request parsing, {@code Connection: close} responses, and an
 * RFC 6455 WebSocket implementation (upgrade handshake, masked-frame
 * decoding, fragmentation, ping/pong, close) are all done here.
 * Outbound frames go through a bounded per-client queue drained by a
 * writer thread (oldest text frame dropped when full), so one slow
 * browser never blocks broadcasts to the others; idle clients are
 * pinged and dropped after ~45 s of silence. Connections and
 * WebSocket clients are capped, requests have an overall deadline,
 * and cross-site browser requests (Origin/Sec-Fetch-Site) to the API
 * and WebSocket are refused, so a random website cannot drive the
 * robot through the driver's browser.
 *
 * <p>Routes:
 * <ul>
 *   <li>{@code GET /} and {@code GET /<pageId>} — the SPA shell
 *       ({@link DashboardAssets}); the client router picks the page.</li>
 *   <li>{@code GET /assets/app.css}, {@code GET /assets/app.js} — embedded assets.</li>
 *   <li>{@code GET /api/pages} — JSON list of pages (id, title, description,
 *       icon, home flag, custom HTML fragment when present).</li>
 *   <li>{@code GET /api/home} — {@link Handler#homeJson()}.</li>
 *   <li>{@code /api/page/<id>/...} — delegated to that page's
 *       {@link Page#onApi(Request)} (see {@link Request} for the path
 *       convention).</li>
 *   <li>{@code GET /ws} with a WebSocket upgrade — live channel;
 *       inbound text goes to {@link Handler#onWsMessage(String)},
 *       outbound via {@link #broadcast(String)}.</li>
 *   <li>Anything else is offered to {@link Handler#handle(Request)};
 *       {@code null} there means 404.</li>
 * </ul>
 *
 * <p>All threads are daemons, so a forgotten {@link #stop()} never keeps
 * the robot app (or a test JVM) alive. Default port is {@value #DEFAULT_PORT}.
 */
public final class DashboardServer {

    public static final int DEFAULT_PORT = 20373;

    private static final int MAX_HEADER_BYTES = 64 * 1024;
    private static final int MAX_BODY_BYTES = 4 * 1024 * 1024;
    private static final int MAX_FRAME_BYTES = 4 * 1024 * 1024;
    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    /** Queued outbound frames per client; oldest text frames drop past this. */
    static final int WS_QUEUE_CAPACITY = 32;
    /** Queued outbound bytes per client; oldest text frames drop past this. */
    static final int WS_QUEUE_MAX_BYTES = 4 * 1024 * 1024;
    /** Concurrent connections (HTTP + WebSocket); excess are refused. */
    static final int MAX_CONNECTIONS = 64;
    /** Concurrent WebSocket clients; further upgrades get a 503. */
    static final int MAX_WS_CLIENTS = 32;
    /** Whole header+body must arrive within this, however slowly it trickles. */
    static final long HTTP_DEADLINE_MS = 60000;
    /** Server ping cadence; a client silent for 3x this is dropped. */
    static final long WS_PING_INTERVAL_MS = 15000;

    /**
     * What the server needs from its owner ({@link UtilDashboard}).
     * The four core methods are required; the rest have defaults.
     */
    public interface Handler {
        /**
         * Fallback for requests the server does not route itself.
         * Return {@code null} for a 404.
         */
        Response handle(Request request);

        /** A WebSocket text message arrived from a browser. */
        void onWsMessage(String message);

        /** Current pages, in sidebar order. */
        List<Page> pages();

        /** JSON for {@code GET /api/home} (title, subtitle, accent, …). */
        String homeJson();

        /** Dashboard title baked into the SPA shell. */
        default String title() {
            return "UtilDashboard";
        }

        /** Dashboard subtitle baked into the SPA shell. */
        default String subtitle() {
            return "";
        }

        /** Accent color (CSS color) baked into the SPA shell. */
        default String accentColor() {
            return "#4f8cff";
        }

        /** Id of the home page, or {@code null}. */
        default String homePageId() {
            return null;
        }

        /** A browser connected to {@code /ws}; use the session to greet it. */
        default void onWsConnect(WsSession session) {
        }

        /** A browser disconnected from {@code /ws}. */
        default void onWsDisconnect(WsSession session) {
        }
    }

    /** One connected WebSocket client. */
    public interface WsSession {
        /** Sends a text frame. Safe to call from any thread. */
        void send(String message);

        boolean isOpen();

        void close();
    }

    private final int requestedPort;
    private final Handler handler;
    private final Set<WsClient> clients =
            Collections.newSetFromMap(new ConcurrentHashMap<WsClient, Boolean>());
    /** Every accepted socket, so stop() can cut in-flight HTTP too. */
    private final Set<Socket> openSockets =
            Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());
    private final Semaphore connectionPermits = new Semaphore(MAX_CONNECTIONS);
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile ServerSocket serverSocket;
    private volatile Thread acceptThread;

    public DashboardServer(Handler handler) {
        this(DEFAULT_PORT, handler);
    }

    public DashboardServer(int port, Handler handler) {
        if (handler == null) {
            throw new IllegalArgumentException("handler must not be null");
        }
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException(
                    "port must be 0-65535, got " + port);
        }
        this.requestedPort = port;
        this.handler = handler;
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    /** Binds and starts accepting. No-op if already running. */
    public synchronized void start() throws IOException {
        if (running.get()) {
            return;
        }
        ServerSocket socket = new ServerSocket();
        try {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(requestedPort));
        } catch (IOException | RuntimeException e) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            throw e;
        }
        serverSocket = socket;
        running.set(true);
        final ServerSocket listener = socket;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop(listener);
            }
        }, "utildashboard-accept-" + getPort());
        thread.setDaemon(true);
        acceptThread = thread;
        thread.start();
    }

    /** Stops accepting and closes every WebSocket client. */
    public synchronized void stop() {
        running.set(false);
        ServerSocket socket = serverSocket;
        serverSocket = null;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
        for (WsClient client : new ArrayList<WsClient>(clients)) {
            client.closeQuietly();
        }
        clients.clear();
        for (Socket open : new ArrayList<Socket>(openSockets)) {
            try {
                open.close();
            } catch (IOException ignored) {
            }
        }
        acceptThread = null;
    }

    public boolean isRunning() {
        return running.get();
    }

    /** The bound port (resolves an ephemeral {@code 0}), else the requested port. */
    public int getPort() {
        ServerSocket socket = serverSocket;
        return socket != null && !socket.isClosed()
                ? socket.getLocalPort() : requestedPort;
    }

    /** Number of connected WebSocket clients. */
    public int clientCount() {
        return clients.size();
    }

    /** Sends a text frame to every connected browser; dead clients are dropped. */
    public void broadcast(String message) {
        if (message == null) {
            return;
        }
        byte[] payload = message.getBytes(StandardCharsets.UTF_8);
        for (WsClient client : clients) {
            client.enqueueText(payload);
        }
    }

    private void acceptLoop(final ServerSocket listener) {
        // Bound to one listener generation: after a stop/start cycle a
        // lingering accept thread must not compete for the new socket.
        while (running.get() && serverSocket == listener) {
            final Socket socket;
            try {
                socket = listener.accept();
            } catch (IOException e) {
                if (running.get() && serverSocket == listener) {
                    // Transient accept failure; avoid a hot spin.
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    continue;
                }
                return;
            }
            if (!connectionPermits.tryAcquire()) {
                // At capacity: refuse rather than spawn unbounded
                // threads for slow-loris / connection-flood clients.
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
                continue;
            }
            openSockets.add(socket);
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        handleConnection(socket, listener);
                    } finally {
                        openSockets.remove(socket);
                        connectionPermits.release();
                    }
                }
            }, "utildashboard-conn");
            worker.setDaemon(true);
            worker.start();
        }
    }

    // ------------------------------------------------------------------
    // HTTP
    // ------------------------------------------------------------------

    /** An HTTP-level rejection carrying the status to answer with. */
    private static final class BadRequest extends IOException {
        final int status;

        BadRequest(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    /**
     * Input stream enforcing an overall deadline: the per-read socket
     * timeout alone lets a client trickle one byte just inside it
     * forever (slow-loris), holding a connection thread indefinitely.
     */
    private static final class DeadlineInputStream extends InputStream {
        private final Socket socket;
        private final InputStream in;
        private volatile long deadlineMs;

        DeadlineInputStream(Socket socket, InputStream in, long timeoutMs) {
            this.socket = socket;
            this.in = in;
            this.deadlineMs = System.currentTimeMillis() + timeoutMs;
        }

        /** WebSocket phase: no deadline (the writer watchdog covers idle). */
        void disableDeadline() throws IOException {
            deadlineMs = Long.MAX_VALUE;
            socket.setSoTimeout(0);
        }

        private void checkDeadline() throws IOException {
            long remaining = deadlineMs - System.currentTimeMillis();
            if (remaining <= 0) {
                throw new SocketTimeoutException("request deadline exceeded");
            }
            socket.setSoTimeout((int) Math.min(15000, Math.max(1, remaining)));
        }

        @Override
        public int read() throws IOException {
            checkDeadline();
            return in.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            checkDeadline();
            return in.read(b, off, len);
        }
    }

    private void handleConnection(Socket socket, ServerSocket listener) {
        WsClient wsClient = null;
        OutputStream out = null;
        try {
            if (serverSocket != listener) {
                return; // stopped/restarted before this worker ran
            }
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(15000);
            DeadlineInputStream deadlineIn = new DeadlineInputStream(
                    socket, socket.getInputStream(), HTTP_DEADLINE_MS);
            InputStream in = new BufferedInputStream(deadlineIn);
            out = socket.getOutputStream();

            String headerBlock = readHeaderBlock(in);
            if (headerBlock == null) {
                return; // clean EOF before any bytes
            }
            String[] lines = headerBlock.split("\r\n|\n", -1);
            String[] requestLine = lines[0].trim().split("\\s+");
            if (requestLine.length != 3
                    || !isToken(requestLine[0])
                    || !requestLine[1].startsWith("/")
                    || requestLine[1].indexOf('\\') >= 0
                    || !("HTTP/1.1".equals(requestLine[2])
                            || "HTTP/1.0".equals(requestLine[2]))) {
                throw new BadRequest(400, "bad request line");
            }
            String method = requestLine[0].toUpperCase(Locale.ROOT);
            String target = requestLine[1];
            for (int i = 0; i < target.length(); i++) {
                char c = target.charAt(i);
                if (c <= 0x20 || c == 0x7F) {
                    throw new BadRequest(400, "bad request target");
                }
            }

            Map<String, String> headers = new LinkedHashMap<String, String>();
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i];
                if (line.isEmpty()) {
                    continue; // trailing split artifacts
                }
                if (line.charAt(0) == ' ' || line.charAt(0) == '\t') {
                    throw new BadRequest(400, "folded header line");
                }
                int colon = line.indexOf(':');
                if (colon <= 0 || !isToken(line.substring(0, colon))) {
                    throw new BadRequest(400, "bad header line");
                }
                String value = line.substring(colon + 1).trim();
                for (int j = 0; j < value.length(); j++) {
                    char c = value.charAt(j);
                    if ((c < 0x20 && c != '\t') || c == 0x7F) {
                        throw new BadRequest(400, "control character in header");
                    }
                }
                putHeader(headers, line.substring(0, colon), value);
            }
            if ("HTTP/1.1".equals(requestLine[2])
                    && headerValue(headers, "Host") == null) {
                throw new BadRequest(400, "missing Host header");
            }

            String rawPath = target;
            String rawQuery = "";
            int question = target.indexOf('?');
            if (question >= 0) {
                rawPath = target.substring(0, question);
                rawQuery = target.substring(question + 1);
            }
            String path = urlDecode(rawPath, false);
            if (path.isEmpty()) {
                path = "/";
            }
            Map<String, String> query = parseQuery(rawQuery);

            // Cross-site guard: this dashboard has no auth (pit LAN),
            // but a random website in the driver's browser must not be
            // able to POST robot actions or open the WebSocket to it.
            // Browsers always send Origin on such requests; non-browser
            // clients (curl, robot code) send none and are unaffected.
            boolean guarded = "/ws".equals(path) || path.startsWith("/api/")
                    || !("GET".equals(method) || "HEAD".equals(method)
                            || "OPTIONS".equals(method));
            if (guarded && isCrossSite(headers)) {
                throw new BadRequest(403, "cross-site request refused");
            }

            // WebSocket upgrade?
            if ("/ws".equals(path) && isWebSocketUpgrade(headers)) {
                String version = headerValue(headers, "Sec-WebSocket-Version");
                if (!"GET".equals(method) || (version != null
                        && !"13".equals(version.trim()))) {
                    writeResponse(out, Response.error(400,
                            "WebSocket upgrade needs GET + version 13"), false);
                    return;
                }
                String key = headerValue(headers, "Sec-WebSocket-Key");
                if (key == null || !isValidWebSocketKey(key.trim())) {
                    writeResponse(out, Response.error(400,
                            "missing or invalid Sec-WebSocket-Key"), false);
                    return;
                }
                if (clients.size() >= MAX_WS_CLIENTS) {
                    writeResponse(out, Response.error(503,
                            "too many WebSocket clients"), false);
                    return;
                }
                String accept = webSocketAccept(key.trim());
                String handshake = "HTTP/1.1 101 Switching Protocols\r\n"
                        + "Upgrade: websocket\r\n"
                        + "Connection: Upgrade\r\n"
                        + "Sec-WebSocket-Accept: " + accept + "\r\n"
                        + "\r\n";
                out.write(handshake.getBytes(StandardCharsets.UTF_8));
                out.flush();
                deadlineIn.disableDeadline();
                wsClient = new WsClient(socket, out, listener);
                clients.add(wsClient);
                wsClient.startWriter();
                try {
                    handler.onWsConnect(wsClient);
                } catch (RuntimeException ignored) {
                }
                wsClient.readLoop(in);
                return;
            }

            String expect = headerValue(headers, "Expect");
            if (expect != null) {
                if ("100-continue".equalsIgnoreCase(expect.trim())) {
                    out.write("HTTP/1.1 100 Continue\r\n\r\n"
                            .getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } else {
                    throw new BadRequest(417, "unsupported Expect: " + expect);
                }
            }
            String body = readBody(in, headers);
            Request request = new Request(method, path, query, headers, body);
            Response response;
            try {
                response = route(request);
            } catch (RuntimeException e) {
                // Detail stays server-side; the client gets a plain 500.
                response = Response.error(500, "internal error");
            }
            if (response == null) {
                response = Response.notFound();
            }
            writeResponse(out, response, "HEAD".equals(method));
        } catch (BadRequest e) {
            if (out != null && wsClient == null) {
                try {
                    writeResponse(out, Response.error(e.status, e.getMessage()),
                            false);
                } catch (IOException ignored) {
                }
            }
        } catch (IOException ignored) {
            // Client went away, timed out, or sent garbage; nothing to do.
        } catch (RuntimeException e) {
            // An uncaught exception on any thread kills the Robot
            // Controller app on Android; drop just this connection.
            Logger.warn("UtilDashboard server", "connection handler failed", e);
        } finally {
            if (wsClient != null) {
                clients.remove(wsClient);
                try {
                    handler.onWsDisconnect(wsClient);
                } catch (RuntimeException ignored) {
                }
                wsClient.closeQuietly();
            } else {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** RFC 7230 token (method and header names). */
    private static boolean isToken(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean token = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'
                    || c >= '0' && c <= '9'
                    || "!#$%&'*+-.^_`|~".indexOf(c) >= 0;
            if (!token) {
                return false;
            }
        }
        return true;
    }

    /**
     * Adds a header, combining duplicates per RFC 7230 — except
     * single-value headers where conflicting duplicates are a
     * request-smuggling signal and are rejected outright.
     */
    private static void putHeader(Map<String, String> headers,
                                  String name, String value) throws BadRequest {
        String existingKey = null;
        for (String key : headers.keySet()) {
            if (key.equalsIgnoreCase(name)) {
                existingKey = key;
                break;
            }
        }
        if (existingKey == null) {
            headers.put(name, value);
            return;
        }
        String existing = headers.get(existingKey);
        if (isSingleValueHeader(name)) {
            if (!existing.equals(value)) {
                throw new BadRequest(400, "conflicting " + name + " headers");
            }
            return;
        }
        headers.put(existingKey, existing + ", " + value);
    }

    private static boolean isSingleValueHeader(String name) {
        return "Content-Length".equalsIgnoreCase(name)
                || "Host".equalsIgnoreCase(name)
                || "Sec-WebSocket-Key".equalsIgnoreCase(name)
                || "Sec-WebSocket-Version".equalsIgnoreCase(name)
                || "Origin".equalsIgnoreCase(name)
                || "Expect".equalsIgnoreCase(name);
    }

    /**
     * True when a browser says this request came from another site:
     * {@code Sec-Fetch-Site: cross-site}, or an {@code Origin} whose
     * authority does not match {@code Host}. No Origin (curl, native
     * clients) is not cross-site.
     */
    private boolean isCrossSite(Map<String, String> headers) {
        String fetchSite = headerValue(headers, "Sec-Fetch-Site");
        if (fetchSite != null
                && "cross-site".equalsIgnoreCase(fetchSite.trim())) {
            return true;
        }
        String origin = headerValue(headers, "Origin");
        if (origin == null) {
            return false;
        }
        origin = origin.trim();
        int schemeEnd = origin.indexOf("://");
        if (schemeEnd <= 0) {
            return true; // includes the opaque Origin: null
        }
        String scheme = origin.substring(0, schemeEnd)
                .toLowerCase(Locale.ROOT);
        String authority = origin.substring(schemeEnd + 3);
        int slash = authority.indexOf('/');
        if (slash >= 0) {
            authority = authority.substring(0, slash);
        }
        String host = headerValue(headers, "Host");
        if (host == null || authority.isEmpty()) {
            return true;
        }
        return !authorityMatches(authority, scheme, host.trim());
    }

    private boolean authorityMatches(String originAuthority, String scheme,
                                     String hostHeader) {
        String[] origin = splitAuthority(originAuthority);
        String[] host = splitAuthority(hostHeader);
        if (!origin[0].equalsIgnoreCase(host[0])) {
            return false;
        }
        int originPort = origin[1] != null ? parsePort(origin[1])
                : "https".equals(scheme) ? 443 : 80;
        // A Host without a port arrived on this server's port.
        int hostPort = host[1] != null ? parsePort(host[1]) : getPort();
        return originPort > 0 && originPort == hostPort;
    }

    /** {@code [host, portOrNull]}; handles bracketed IPv6 literals. */
    private static String[] splitAuthority(String authority) {
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close >= 0) {
                String rest = authority.substring(close + 1);
                return new String[]{authority.substring(0, close + 1),
                        rest.startsWith(":") ? rest.substring(1) : null};
            }
        }
        int colon = authority.lastIndexOf(':');
        if (colon > 0) {
            return new String[]{authority.substring(0, colon),
                    authority.substring(colon + 1)};
        }
        return new String[]{authority, null};
    }

    private static int parsePort(String value) {
        try {
            int port = Integer.parseInt(value);
            return port >= 0 && port <= 65535 ? port : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** RFC 6455: the key is a base64-encoded 16-byte nonce. */
    private static boolean isValidWebSocketKey(String key) {
        if (key.length() != 24 || !key.endsWith("==")) return false;
        for (int i = 0; i < 22; i++) {
            if (BASE64_ALPHABET.indexOf(key.charAt(i)) < 0) return false;
        }
        return (BASE64_ALPHABET.indexOf(key.charAt(21)) & 15) == 0;
    }

    private Response route(Request request) {
        String path = request.path;
        boolean get = "GET".equals(request.method) || "HEAD".equals(request.method);

        if (get && "/assets/app.css".equals(path)) {
            return new Response(200, Response.CSS, DashboardAssets.css())
                    .header("Cache-Control", "no-cache");
        }
        if (get && "/assets/app.js".equals(path)) {
            return new Response(200, Response.JAVASCRIPT, DashboardAssets.js())
                    .header("Cache-Control", "no-cache");
        }
        if (get && "/favicon.ico".equals(path)) {
            return new Response(204, Response.TEXT, "");
        }
        if (get && "/api/pages".equals(path)) {
            return Response.json(pagesJson());
        }
        if (get && "/api/home".equals(path)) {
            String home = handler.homeJson();
            return Response.json(home == null ? "{}" : home);
        }
        if (path.startsWith("/api/page/")) {
            Response response = routePageApi(request);
            if (response != null) {
                return response;
            }
            // Unknown page: give the handler a chance, else 404. A
            // known page that declined returns its own 404 above, so
            // its onApi is never re-entered through the handler.
            Response fallback = handler.handle(request);
            return fallback != null ? fallback : Response.notFound("no such page API");
        }
        if (path.startsWith("/api/")) {
            Response fallback = handler.handle(request);
            return fallback != null ? fallback : Response.notFound();
        }
        if (get && isSpaPath(path)) {
            return Response.html(DashboardAssets.html(
                    handler.title(), handler.subtitle(), handler.accentColor()))
                    .header("Cache-Control", "no-store");
        }
        Response fallback = handler.handle(request);
        return fallback != null ? fallback : Response.notFound();
    }

    /** {@code /} or a single path segment (a page id) serves the SPA shell. */
    private static boolean isSpaPath(String path) {
        if ("/".equals(path)) {
            return true;
        }
        String segment = path.substring(1);
        return !segment.isEmpty() && segment.indexOf('/') < 0
                && segment.indexOf('.') < 0;
    }

    private Response routePageApi(Request request) {
        String rest = request.path.substring("/api/page/".length());
        int slash = rest.indexOf('/');
        String pageId = slash < 0 ? rest : rest.substring(0, slash);
        String subPath = slash < 0 ? "/" : rest.substring(slash);
        if (pageId.isEmpty()) {
            return null;
        }
        Page page = findPage(pageId);
        if (page == null) {
            return null;
        }
        // Offer the suffix path first ("/data"), then the full path, so
        // either convention works in page code. A page that handled the
        // request returns a response; only null means "not mine".
        Response response = invokePageApi(page, request, subPath);
        return response != null ? response
                : Response.notFound("no such page API");
    }

    static Response invokePageApi(Page page, Request request, String subPath) {
        Request suffixRequest = new Request(request.method, subPath,
                request.fullPath, subPath, request.query, request.headers, request.body);
        Response response = page.onApi(suffixRequest);
        // A 404 is retried only for side-effect-free GET/HEAD, so pages
        // routing on the full path keep working without a POST running twice.
        boolean retry = response == null || (response.status == 404
                && ("GET".equals(request.method) || "HEAD".equals(request.method)));
        if (retry && !subPath.equals(request.fullPath)) {
            Response full = page.onApi(suffixRequest.withPath(request.fullPath));
            return full != null ? full : response;
        }
        return response;
    }

    private Page findPage(String id) {
        List<Page> pages = handler.pages();
        if (pages == null) {
            return null;
        }
        for (Page page : pages) {
            if (page != null && id.equals(page.id())) {
                return page;
            }
        }
        return null;
    }

    private String pagesJson() {
        List<Page> pages = handler.pages();
        if (pages == null) {
            pages = Collections.emptyList();
        }
        List<Page> sorted = new ArrayList<Page>();
        for (Page page : pages) {
            if (page != null && page.id() != null && !page.id().isEmpty()) {
                sorted.add(page);
            }
        }
        Collections.sort(sorted, new Comparator<Page>() {
            @Override
            public int compare(Page a, Page b) {
                return Integer.compare(a.order(), b.order());
            }
        });
        String homeId = handler.homePageId();
        StringBuilder out = new StringBuilder();
        out.append("{\"homePageId\":").append(Json.quote(homeId));
        out.append(",\"pages\":[");
        boolean first = true;
        for (Page page : sorted) {
            if (!first) {
                out.append(',');
            }
            first = false;
            String html = safe(page.html());
            Json.Builder pageJson = Json.obj()
                    .put("id", page.id())
                    .put("title", page.title())
                    .put("description", safe(page.description()))
                    .put("icon", safe(page.icon()))
                    .put("order", page.order())
                    .put("home", page.id() != null && page.id().equals(homeId))
                    .put("html", html);
            if (page instanceof PageGroup) {
                pageJson.putRaw("group",
                        ((PageGroup) page).layoutJson());
            }
            out.append(pageJson.build());
        }
        out.append("]}");
        return out.toString();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    // ------------------------------------------------------------------
    // HTTP parsing / writing helpers
    // ------------------------------------------------------------------

    /**
     * Reads up to the blank line ending the headers. {@code null} only
     * on a clean EOF before any byte; a partial header block is a 400
     * and an oversized one a 431, never silently processed.
     */
    private static String readHeaderBlock(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int matched = 0; // progress matching "\r\n\r\n" (also accept "\n\n")
        int previous = -1;
        while (true) {
            int b = in.read();
            if (b < 0) {
                if (buffer.size() == 0) {
                    return null;
                }
                throw new BadRequest(400, "connection closed mid-headers");
            }
            buffer.write(b);
            if (buffer.size() > MAX_HEADER_BYTES) {
                throw new BadRequest(431, "request headers too large");
            }
            if (b == '\n' && previous == '\n') {
                break;
            }
            if (matched == 0 && b == '\r') matched = 1;
            else if (matched == 1 && b == '\n') matched = 2;
            else if (matched == 2 && b == '\r') matched = 3;
            else if (matched == 3 && b == '\n') break;
            else matched = b == '\r' ? 1 : 0;
            if (b != '\r') {
                previous = b;
            }
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String readBody(InputStream in, Map<String, String> headers)
            throws IOException {
        String transferEncoding = headerValue(headers, "Transfer-Encoding");
        String contentLength = headerValue(headers, "Content-Length");
        if (transferEncoding != null) {
            if (contentLength != null) {
                // Both framings at once is a smuggling signal.
                throw new BadRequest(400,
                        "both Transfer-Encoding and Content-Length");
            }
            if (!"chunked".equalsIgnoreCase(transferEncoding.trim())) {
                throw new BadRequest(501,
                        "unsupported Transfer-Encoding: " + transferEncoding);
            }
            return new String(readChunked(in), StandardCharsets.UTF_8);
        }
        if (contentLength == null) {
            return "";
        }
        String trimmed = contentLength.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            if (!Character.isDigit(trimmed.charAt(i))) {
                throw new BadRequest(400, "invalid Content-Length");
            }
        }
        long length;
        try {
            length = Long.parseLong(trimmed);
        } catch (NumberFormatException e) {
            throw new BadRequest(400, "invalid Content-Length");
        }
        if (length > MAX_BODY_BYTES) {
            throw new BadRequest(413, "request body too large");
        }
        if (length == 0) {
            return "";
        }
        byte[] body = readFully(in, (int) length);
        return new String(body, StandardCharsets.UTF_8);
    }

    private static byte[] readChunked(InputStream in) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            if (sizeLine == null) {
                throw new BadRequest(400, "connection closed mid-body");
            }
            int semicolon = sizeLine.indexOf(';');
            String sizeText = (semicolon >= 0
                    ? sizeLine.substring(0, semicolon) : sizeLine).trim();
            if (sizeText.isEmpty() || sizeText.length() > 8) {
                throw new BadRequest(400, "bad chunk size");
            }
            for (int i = 0; i < sizeText.length(); i++) {
                if (Character.digit(sizeText.charAt(i), 16) < 0) {
                    throw new BadRequest(400, "bad chunk size");
                }
            }
            long size = Long.parseLong(sizeText, 16);
            if (size == 0) {
                // Trailer headers end with a blank line.
                for (int trailers = 0; ; trailers++) {
                    String trailer = readLine(in);
                    if (trailer == null || trailer.isEmpty()) {
                        break;
                    }
                    if (trailers >= 100 || trailer.indexOf(':') <= 0) {
                        throw new BadRequest(400, "bad chunk trailer");
                    }
                }
                break;
            }
            if (body.size() + size > MAX_BODY_BYTES) {
                throw new BadRequest(413, "request body too large");
            }
            body.write(readFully(in, (int) size));
            // Exactly one CRLF (or bare LF) must follow the chunk data;
            // anything else means the stream is desynchronized.
            int first = in.read();
            if (first == '\r') {
                if (in.read() != '\n') {
                    throw new BadRequest(400, "bad chunk terminator");
                }
            } else if (first != '\n') {
                throw new BadRequest(400, "bad chunk terminator");
            }
        }
        return body.toByteArray();
    }

    /** One CRLF/LF-terminated line; {@code null} only on clean EOF. */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        boolean any = false;
        while ((b = in.read()) >= 0) {
            any = true;
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                line.write(b);
            }
            if (line.size() > 8192) {
                throw new BadRequest(400, "line too long");
            }
        }
        if (!any && line.size() == 0) {
            return null;
        }
        return new String(line.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] readFully(InputStream in, int length) throws IOException {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(data, offset, length - offset);
            if (read < 0) {
                throw new EOFException("unexpected end of stream");
            }
            offset += read;
        }
        return data;
    }

    private static void writeResponse(OutputStream out, Response response, boolean headOnly)
            throws IOException {
        // 1xx/204/304 responses carry no body, whatever the page set.
        boolean noBody = response.status < 200 || response.status == 204
                || response.status == 304;
        // Open a file body before writing headers, so a file deleted
        // since the response was built becomes a clean 500 instead of
        // a truncated 200.
        InputStream fileIn = null;
        if (!headOnly && !noBody && response.fileBody != null) {
            try {
                fileIn = new FileInputStream(response.fileBody);
            } catch (IOException e) {
                response = Response.error(500, "could not read file");
                noBody = false;
            }
        }
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(response.status).append(' ')
                .append(Response.statusText(response.status)).append("\r\n");
        head.append("Content-Type: ").append(response.contentType).append("\r\n");
        if (response.status != 304 && response.contentLength >= 0) {
            // Streaming bodies (MJPEG feeds) have no length up
            // front; Connection: close ends the body.
            head.append("Content-Length: ")
                    .append(noBody ? 0 : response.contentLength).append("\r\n");
        }
        head.append("Connection: close\r\n");
        Map<String, String> extra = response.headers();
        boolean hasCacheControl = false;
        for (Map.Entry<String, String> header : extra.entrySet()) {
            String name = header.getKey();
            if ("Cache-Control".equalsIgnoreCase(name)) {
                hasCacheControl = true;
            }
            if ("Content-Length".equalsIgnoreCase(name)
                    || "Content-Type".equalsIgnoreCase(name)
                    || "Connection".equalsIgnoreCase(name)) {
                continue;
            }
            head.append(name).append(": ").append(header.getValue())
                    .append("\r\n");
        }
        if (!hasCacheControl) {
            head.append("Cache-Control: no-store\r\n");
        }
        if (!hasHeader(extra, "X-Content-Type-Options")) {
            head.append("X-Content-Type-Options: nosniff\r\n");
        }
        if (!hasHeader(extra, "Content-Security-Policy")) {
            // The dashboard must never be framed by another site
            // (clickjacking the OpMode Start button). frame-ancestors
            // alone does not restrict the SPA/custom-page scripts.
            head.append("Content-Security-Policy: frame-ancestors 'self'\r\n");
        }
        if (!hasHeader(extra, "Referrer-Policy")) {
            head.append("Referrer-Policy: no-referrer\r\n");
        }
        head.append("\r\n");
        try {
            out.write(head.toString().getBytes(StandardCharsets.UTF_8));
            if (!headOnly && !noBody) {
                if (fileIn != null) {
                    streamFile(out, fileIn, response.contentLength);
                } else if (response.streamWriter != null) {
                    response.streamWriter.write(out);
                } else if (response.bodyBytes.length > 0) {
                    out.write(response.bodyBytes);
                }
            }
            out.flush();
        } finally {
            if (fileIn != null) {
                try {
                    fileIn.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static boolean hasHeader(Map<String, String> headers, String name) {
        for (String key : headers.keySet()) {
            if (name.equalsIgnoreCase(key)) {
                return true;
            }
        }
        return false;
    }

    /** Streams exactly the advertised length (the file may still grow). */
    private static void streamFile(OutputStream out, InputStream fileIn,
                                   long contentLength) throws IOException {
        byte[] chunk = new byte[16384];
        long remaining = contentLength;
        while (remaining > 0) {
            int read = fileIn.read(chunk, 0,
                    (int) Math.min(chunk.length, remaining));
            if (read < 0) {
                break; // file shrank; Connection: close ends the body
            }
            out.write(chunk, 0, read);
            remaining -= read;
        }
    }

    private static String headerValue(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (name.equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        LinkedHashMap<String, String> query = new LinkedHashMap<String, String>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return query;
        }
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int equals = pair.indexOf('=');
            if (equals < 0) {
                query.put(urlDecode(pair, true), "");
            } else {
                query.put(urlDecode(pair.substring(0, equals), true),
                        urlDecode(pair.substring(equals + 1), true));
            }
        }
        return query;
    }

    /** Percent-decoding; {@code +} means space only in query strings. */
    static String urlDecode(String value, boolean plusAsSpace) {
        if (value == null) {
            return "";
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(value.length());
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
            if (c == '+' && plusAsSpace) {
                bytes.write(' ');
            } else if (c < 0x80) {
                bytes.write(c);
            } else {
                // By code point, so supplementary characters (emoji in
                // a page id or query) survive instead of encoding each
                // surrogate half as invalid UTF-8.
                int codePoint = value.codePointAt(i);
                byte[] encoded = new String(Character.toChars(codePoint))
                        .getBytes(StandardCharsets.UTF_8);
                bytes.write(encoded, 0, encoded.length);
                i += Character.charCount(codePoint) - 1;
            }
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------
    // WebSocket
    // ------------------------------------------------------------------

    private static boolean isWebSocketUpgrade(Map<String, String> headers) {
        return hasToken(headerValue(headers, "Upgrade"), "websocket")
                && hasToken(headerValue(headers, "Connection"), "upgrade");
    }

    /** Comma-separated header token match (not a substring match). */
    private static boolean hasToken(String headerValue, String token) {
        if (headerValue == null) {
            return false;
        }
        for (String part : headerValue.split(",")) {
            if (token.equalsIgnoreCase(part.trim())) {
                return true;
            }
        }
        return false;
    }

    private static final String BASE64_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    // java.util.Base64 is unavailable on Android API 24 and 25.
    private static String encodeBase64(byte[] bytes) {
        StringBuilder out = new StringBuilder((bytes.length + 2) / 3 * 4);
        for (int i = 0; i < bytes.length; i += 3) {
            int a = bytes[i] & 0xFF;
            boolean second = i + 1 < bytes.length;
            boolean third = i + 2 < bytes.length;
            int b = second ? bytes[i + 1] & 0xFF : 0;
            int c = third ? bytes[i + 2] & 0xFF : 0;
            out.append(BASE64_ALPHABET.charAt(a >>> 2))
                    .append(BASE64_ALPHABET.charAt(((a & 3) << 4) | (b >>> 4)))
                    .append(second ? BASE64_ALPHABET.charAt(((b & 15) << 2) | (c >>> 6)) : '=')
                    .append(third ? BASE64_ALPHABET.charAt(c & 63) : '=');
        }
        return out.toString();
    }

    static String webSocketAccept(String key) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha1.digest(
                    (key + WS_GUID).getBytes(StandardCharsets.UTF_8));
            return encodeBase64(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 unavailable", e);
        }
    }

    private final class WsClient implements WsSession {
        private final Socket socket;
        private final OutputStream out;
        private final ServerSocket listener;
        private final Object writeLock = new Object();
        private final Object queueLock = new Object();
        private final CountDownLatch writerFinished = new CountDownLatch(1);
        // Bounded outbound queue drained by a writer thread, so a slow or
        // dead browser can never block broadcast() (and with it the ticker
        // or robot code) or starve the other clients. When the queue is
        // full the oldest queued text frame is dropped: for live telemetry
        // the newest snapshot is the only one that matters. Control frames
        // (pong/close) are never dropped.
        private final ArrayBlockingQueue<Object[]> queue =
                new ArrayBlockingQueue<Object[]>(WS_QUEUE_CAPACITY);
        private volatile boolean open = true;
        private volatile boolean terminated = false;
        private boolean closeQueued = false; // guarded by queueLock
        private long queuedBytes = 0; // guarded by queueLock
        private volatile long lastReadMs = System.currentTimeMillis();
        private long lastPingMs = System.currentTimeMillis();

        WsClient(Socket socket, OutputStream out, ServerSocket listener) {
            this.socket = socket;
            this.out = out;
            this.listener = listener;
        }

        void startWriter() {
            Thread writer = new Thread(new Runnable() {
                @Override
                public void run() {
                    writeLoop();
                }
            }, "utildashboard-ws-writer");
            writer.setDaemon(true);
            writer.start();
        }

        private void writeLoop() {
            try {
                while (!terminated) {
                    long now = System.currentTimeMillis();
                    // Drop clients that have sent nothing (not even a
                    // pong) for 3 ping intervals. Checked every round,
                    // not only when idle: a steady broadcast stream must
                    // not keep a half-open connection alive forever.
                    if (now - lastReadMs > WS_PING_INTERVAL_MS * 3) {
                        break;
                    }
                    long waitMs = Math.max(1, Math.min(WS_PING_INTERVAL_MS,
                            WS_PING_INTERVAL_MS - (now - lastPingMs)));
                    Object[] frame = queue.poll(waitMs, TimeUnit.MILLISECONDS);
                    if (frame == null) {
                        writeFrame(0x9, new byte[0]);
                        lastPingMs = System.currentTimeMillis();
                        continue;
                    }
                    synchronized (queueLock) {
                        queuedBytes -= ((byte[]) frame[1]).length;
                    }
                    writeFrame((Integer) frame[0], (byte[]) frame[1]);
                    if ((Integer) frame[0] == 0x8) {
                        break;
                    }
                    // Ping on cadence even under broadcast traffic, or
                    // healthy browsers (which only pong when pinged)
                    // would look silent and be dropped above.
                    if (System.currentTimeMillis() - lastPingMs
                            >= WS_PING_INTERVAL_MS) {
                        writeFrame(0x9, new byte[0]);
                        lastPingMs = System.currentTimeMillis();
                    }
                }
            } catch (IOException e) {
                // Client went away mid-write.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                closeQuietly();
                writerFinished.countDown();
            }
        }

        void enqueueText(byte[] payload) {
            enqueue(0x1, payload);
        }

        private void enqueue(int opcode, byte[] payload) {
            synchronized (queueLock) {
                if (terminated || (closeQueued && opcode != 0x8)) {
                    return; // nothing may follow a close frame
                }
                if (opcode == 0x8) {
                    if (closeQueued) {
                        return; // exactly one close frame
                    }
                    closeQueued = true;
                }
                Object[] frame = new Object[]{opcode, payload};
                // Make room by evicting oldest text frames until both
                // the frame-count and byte caps admit this frame. A
                // single frame larger than the byte cap is allowed
                // into an empty queue rather than never delivered.
                while (queue.remainingCapacity() == 0
                        || (opcode == 0x1 && queuedBytes > 0
                                && queuedBytes + payload.length
                                        > WS_QUEUE_MAX_BYTES)) {
                    if (!evictOldestText()) {
                        break;
                    }
                }
                if (queue.offer(frame)) {
                    queuedBytes += payload.length;
                    return;
                }
                if (opcode != 0x1) {
                    // A control frame with nowhere to go: the client
                    // is hopelessly behind; drop it rather than block.
                    closeQuietly();
                }
                // else: drop the new text frame; a fresher one follows.
            }
        }

        /** Caller holds queueLock. */
        private boolean evictOldestText() {
            for (Object[] queued : queue) {
                if ((Integer) queued[0] == 0x1 && queue.remove(queued)) {
                    queuedBytes -= ((byte[]) queued[1]).length;
                    return true;
                }
            }
            return false;
        }

        @Override
        public void send(String message) {
            if (message != null) {
                enqueue(0x1, message.getBytes(StandardCharsets.UTF_8));
            }
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            // Non-blocking: the writer flushes the close frame and
            // then closes the socket. Blocking the caller (often robot
            // code) on a slow browser is what the queue exists to avoid.
            open = false;
            enqueue(0x8, new byte[0]);
        }

        void closeQuietly() {
            open = false;
            terminated = true;
            clients.remove(this);
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }

        private void writeFrame(int opcode, byte[] payload) throws IOException {
            synchronized (writeLock) {
                ByteArrayOutputStream frame = new ByteArrayOutputStream();
                frame.write(0x80 | opcode);
                int length = payload.length;
                if (length < 126) {
                    frame.write(length);
                } else if (length <= 0xFFFF) {
                    frame.write(126);
                    frame.write((length >>> 8) & 0xFF);
                    frame.write(length & 0xFF);
                } else {
                    frame.write(127);
                    long longLength = length;
                    for (int shift = 56; shift >= 0; shift -= 8) {
                        frame.write((int) ((longLength >>> shift) & 0xFF));
                    }
                }
                frame.write(payload, 0, payload.length);
                out.write(frame.toByteArray());
                out.flush();
            }
        }

        /** RFC 6455 failure: close with the given code, stop reading. */
        private void protocolError(int code) {
            open = false;
            enqueue(0x8, new byte[]{(byte) (code >>> 8), (byte) code});
        }

        void readLoop(InputStream in) {
            ByteArrayOutputStream fragments = null;
            int fragmentOpcode = -1;
            try {
                while (open && running.get() && serverSocket == listener) {
                    int first = in.read();
                    if (first < 0) {
                        break;
                    }
                    int second = in.read();
                    if (second < 0) {
                        break;
                    }
                    lastReadMs = System.currentTimeMillis();
                    boolean fin = (first & 0x80) != 0;
                    int rsv = first & 0x70;
                    int opcode = first & 0x0F;
                    boolean masked = (second & 0x80) != 0;
                    long length = second & 0x7F;
                    boolean minimal = true;
                    if (length == 126) {
                        length = (readByte(in) << 8) | readByte(in);
                        minimal = length >= 126;
                    } else if (length == 127) {
                        length = 0;
                        for (int i = 0; i < 8; i++) {
                            length = (length << 8) | readByte(in);
                        }
                        minimal = length > 0xFFFF;
                    }
                    // Client frames must be masked, RSV bits must be 0
                    // (no extensions negotiated), control frames must be
                    // unfragmented and <=125 bytes, and the length must
                    // use the shortest encoding (RFC 6455 section 5.2).
                    boolean control = opcode >= 0x8;
                    if (!masked || rsv != 0 || length < 0 || !minimal
                            || (control && (!fin || length > 125))) {
                        protocolError(1002);
                        break;
                    }
                    if (length > MAX_FRAME_BYTES) {
                        protocolError(1009); // message too big
                        break;
                    }
                    byte[] mask = readFully(in, 4);
                    byte[] payload = readFully(in, (int) length);
                    for (int i = 0; i < payload.length; i++) {
                        payload[i] = (byte) (payload[i] ^ mask[i % 4]);
                    }

                    switch (opcode) {
                        case 0x8: // close
                            if (payload.length == 1
                                    || (payload.length >= 2
                                            && !isValidCloseCode(payload))) {
                                protocolError(1002);
                            } else {
                                open = false;
                                enqueue(0x8, payload);
                            }
                            return;
                        case 0x9: // ping -> pong, same payload
                            enqueue(0xA, payload);
                            break;
                        case 0xA: // pong: liveness already recorded
                            break;
                        case 0x1: // text
                        case 0x2: // binary (treated as text; dashboard speaks JSON)
                            if (fragments != null) {
                                protocolError(1002);
                                return;
                            }
                            if (fin) {
                                deliverText(opcode, payload);
                            } else {
                                fragments = new ByteArrayOutputStream();
                                fragmentOpcode = opcode;
                                fragments.write(payload, 0, payload.length);
                            }
                            break;
                        case 0x0: // continuation
                            if (fragments == null) {
                                protocolError(1002);
                                return;
                            }
                            fragments.write(payload, 0, payload.length);
                            if (fragments.size() > MAX_FRAME_BYTES) {
                                protocolError(1009);
                                return;
                            }
                            if (fin) {
                                deliverText(fragmentOpcode,
                                        fragments.toByteArray());
                                fragments = null;
                                fragmentOpcode = -1;
                            }
                            break;
                        default:
                            protocolError(1002);
                            return;
                    }
                }
            } catch (IOException ignored) {
                // Client disconnected.
            } finally {
                boolean closing;
                synchronized (queueLock) {
                    closing = closeQueued;
                }
                // Dequeuing a close frame does not mean it reached the socket.
                if (closing) {
                    try {
                        writerFinished.await(250, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                closeQuietly();
            }
        }

        private int readByte(InputStream in) throws IOException {
            int b = in.read();
            if (b < 0) {
                throw new EOFException("unexpected end of stream");
            }
            return b;
        }

        private boolean isValidCloseCode(byte[] payload) {
            int code = ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF);
            // 1005/1006/1015 are reserved and must never appear on
            // the wire; 1004 is reserved too.
            return code >= 1000 && code < 5000
                    && code != 1004 && code != 1005 && code != 1006
                    && code != 1015;
        }

        /**
         * Text frames must be valid UTF-8 (RFC 6455 section 8.1):
         * fail with 1007 instead of delivering replacement characters
         * that JSON parsing would silently mangle. Binary frames keep
         * the lenient treatment (the dashboard speaks JSON text).
         */
        private void deliverText(int opcode, byte[] payload) {
            if (opcode == 0x1) {
                CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT);
                try {
                    deliver(decoder.decode(ByteBuffer.wrap(payload)).toString());
                } catch (CharacterCodingException e) {
                    protocolError(1007);
                }
            } else {
                deliver(new String(payload, StandardCharsets.UTF_8));
            }
        }

        private void deliver(String message) {
            try {
                handler.onWsMessage(message);
            } catch (RuntimeException ignored) {
                // A bad message must not kill the connection.
            }
        }
    }
}
