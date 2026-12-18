package com.rmsftc.utils.ftc.dashboard;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Wire-protocol tests for {@link DashboardServer} (HTTP parsing,
 * WebSocket framing, backpressure, cross-site guard), plus the
 * {@link Json} / {@link Response} / {@link DashboardAssets} pieces
 * whose output reaches the browser. Raw sockets throughout: these
 * are exactly the bytes a browser (or an attacker) sends.
 */
class DashboardProtocolTest {

    private final List<DashboardServer> servers = new ArrayList<DashboardServer>();
    private final List<Socket> sockets = new ArrayList<Socket>();
    private UtilDashboard dashboard;

    @AfterEach
    void tearDown() throws Exception {
        for (Socket socket : sockets) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
        for (DashboardServer server : servers) {
            server.stop();
        }
        if (dashboard != null) {
            dashboard.stop();
        }
    }

    // ------------------------------------------------------------------
    // Test handler / pages
    // ------------------------------------------------------------------

    private static class StubHandler implements DashboardServer.Handler {
        final BlockingQueue<String> wsMessages = new LinkedBlockingQueue<String>();
        final List<DashboardServer.WsSession> sessions =
                Collections.synchronizedList(new ArrayList<DashboardServer.WsSession>());
        final AtomicInteger handleCalls = new AtomicInteger();
        final List<Page> pages = new ArrayList<Page>();
        volatile Response fallback;

        @Override
        public Response handle(Request request) {
            handleCalls.incrementAndGet();
            if (fallback != null) {
                return fallback;
            }
            if (!request.path.startsWith("/api/")) {
                return null; // like UtilDashboard: unknown path 404s
            }
            // Echo the body so body-parsing tests can see it.
            return Response.text(request.method + " " + request.path
                    + " body=[" + request.body + "]");
        }

        @Override
        public void onWsMessage(String message) {
            wsMessages.add(message);
        }

        @Override
        public List<Page> pages() {
            return pages;
        }

        @Override
        public String homeJson() {
            return "{\"title\":\"Test\"}";
        }

        @Override
        public void onWsConnect(DashboardServer.WsSession session) {
            sessions.add(session);
            session.send("hello");
        }
    }

    private static Page page(final String id, final AtomicInteger apiCalls) {
        return new Page() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public String title() {
                return id;
            }

            @Override
            public Response onApi(Request request) {
                if (apiCalls != null) {
                    apiCalls.incrementAndGet();
                }
                return null; // always decline
            }
        };
    }

    private DashboardServer start(StubHandler handler) throws IOException {
        DashboardServer server = new DashboardServer(0, handler);
        server.start();
        servers.add(server);
        return server;
    }

    // ------------------------------------------------------------------
    // Raw HTTP helpers
    // ------------------------------------------------------------------

    private Socket connect(int port) throws IOException {
        Socket socket = new Socket("127.0.0.1", port);
        socket.setSoTimeout(5000);
        sockets.add(socket);
        return socket;
    }

    /** Sends one raw request and reads the whole response (Connection: close). */
    private String http(int port, String raw) throws IOException {
        Socket socket = connect(port);
        OutputStream out = socket.getOutputStream();
        out.write(raw.getBytes(StandardCharsets.UTF_8));
        out.flush();
        return readAll(socket);
    }

    private static String readAll(Socket socket) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        InputStream in = socket.getInputStream();
        int read;
        while ((read = in.read(chunk)) >= 0) {
            all.write(chunk, 0, read);
        }
        return new String(all.toByteArray(), StandardCharsets.UTF_8);
    }

    private String get(int port, String path) throws IOException {
        return http(port, "GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1:"
                + port + "\r\n\r\n");
    }

    private static int statusOf(String response) {
        return Integer.parseInt(response.substring(9, 12));
    }

    // ------------------------------------------------------------------
    // HTTP basics
    // ------------------------------------------------------------------

    @Test
    void spaAndSecurityHeaders() throws Exception {
        DashboardServer server = start(new StubHandler());
        String response = get(server.getPort(), "/");
        assertEquals(200, statusOf(response));
        assertTrue(response.contains("X-Content-Type-Options: nosniff"), response);
        assertTrue(response.contains("frame-ancestors 'self'"), response);
        assertTrue(response.contains("Connection: close"), response);
        assertEquals(200, statusOf(get(server.getPort(), "/assets/app.js")));
        assertEquals(200, statusOf(get(server.getPort(), "/api/pages")));
        assertEquals(404, statusOf(get(server.getPort(), "/no/such/path.txt")));
        assertEquals(404, statusOf(
                get(server.getPort(), "/%2e%2e/%2e%2e/etc/passwd")));
    }

    @Test
    void headHasLengthButNoBody() throws Exception {
        DashboardServer server = start(new StubHandler());
        String response = http(server.getPort(),
                "HEAD / HTTP/1.1\r\nHost: x\r\n\r\n");
        String[] parts = response.split("\r\n\r\n", 2);
        assertEquals(200, statusOf(response));
        assertTrue(parts[0].contains("Content-Length: ")
                && !parts[0].contains("Content-Length: 0\r\n"), parts[0]);
        assertEquals("", parts.length > 1 ? parts[1] : "");
    }

    @Test
    void noBodyStatusSuppressesBody() throws Exception {
        StubHandler handler = new StubHandler();
        handler.fallback = new Response(204, Response.TEXT, "hello");
        DashboardServer server = start(handler);
        String response = get(server.getPort(), "/api/thing");
        assertEquals(204, statusOf(response));
        assertTrue(response.contains("Content-Length: 0"), response);
        assertFalse(response.contains("hello"), response);
    }

    @Test
    void knownPageDeclineIsFinalNotReenteredThroughHandler() throws Exception {
        StubHandler handler = new StubHandler();
        AtomicInteger apiCalls = new AtomicInteger();
        handler.pages.add(page("custom", apiCalls));
        DashboardServer server = start(handler);
        String response = http(server.getPort(),
                "POST /api/page/custom/action HTTP/1.1\r\nHost: x\r\n"
                        + "Content-Length: 0\r\n\r\n");
        assertEquals(404, statusOf(response));
        // Suffix offer + full-path offer, and no second round via
        // handler.handle (which would run side effects twice more).
        assertEquals(2, apiCalls.get());
        assertEquals(0, handler.handleCalls.get());
    }

    @Test
    void page404DoesNotReplayPost() throws Exception {
        UtilDashboard dashboard = new UtilDashboard().port(0).broadcastIntervalMs(0);
        AtomicInteger calls = new AtomicInteger();
        dashboard.addPage(new Page() {
            @Override public String id() { return "custom"; }
            @Override public String title() { return "Custom"; }
            @Override public Response onApi(Request request) {
                calls.incrementAndGet();
                return Response.notFound("requested record not found");
            }
        });
        dashboard.start();
        try {
            String response = http(dashboard.getPort(),
                    "POST /api/page/custom/action HTTP/1.1\r\nHost: x\r\n"
                            + "Content-Length: 0\r\n\r\n");
            assertEquals(404, statusOf(response));
            assertEquals(1, calls.get());
            assertTrue(response.contains("requested record not found"), response);
        } finally {
            dashboard.stop();
        }
    }

    @Test
    void getPageRoutingOnFullPathStillWorksAfter404() throws Exception {
        UtilDashboard dashboard = new UtilDashboard().port(0).broadcastIntervalMs(0);
        dashboard.addPage(new Page() {
            @Override public String id() { return "legacy"; }
            @Override public String title() { return "Legacy"; }
            @Override public Response onApi(Request request) {
                return "/api/page/legacy/data".equals(request.path())
                        ? Response.json("{\"ok\":true}") : Response.notFound();
            }
        });
        dashboard.start();
        try {
            String response = get(dashboard.getPort(), "/api/page/legacy/data");
            assertEquals(200, statusOf(response));
            assertTrue(response.contains("\"ok\":true"), response);
        } finally {
            dashboard.stop();
        }
    }

    @Test
    void startTakesOverStaleDashboardAndBindFailureDoesNotThrow() throws Exception {
        int port;
        try (java.net.ServerSocket probe = new java.net.ServerSocket(0)) {
            port = probe.getLocalPort();
        }
        UtilDashboard stale = UtilDashboard.create().port(port).broadcastIntervalMs(0).start();
        UtilDashboard fresh = UtilDashboard.create().port(port).broadcastIntervalMs(0);
        try {
            assertTrue(stale.isRunning());
            fresh.start();
            assertTrue(fresh.isRunning());
            assertFalse(stale.isRunning());
        } finally {
            fresh.stop();
            stale.stop();
        }
        try (java.net.ServerSocket other = new java.net.ServerSocket(port)) {
            UtilDashboard blocked = new UtilDashboard().port(port).broadcastIntervalMs(0);
            blocked.start();
            assertFalse(blocked.isRunning());
        }
    }

    @Test
    void fileDownloadStreamsFullContent(@TempDir File dir) throws Exception {
        File file = new File(dir, "match.log");
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < 20000; i++) {
            content.append("line ").append(i).append('\n');
        }
        FileWriter writer = new FileWriter(file);
        writer.write(content.toString());
        writer.close();

        StubHandler handler = new StubHandler();
        handler.fallback = Response.download(file);
        DashboardServer server = start(handler);
        String response = get(server.getPort(), "/api/download");
        assertEquals(200, statusOf(response));
        assertTrue(response.endsWith(content.toString()));
        // In-memory view still works for callers that ask for it.
        assertEquals(content.toString(), handler.fallback.body());
    }

    // ------------------------------------------------------------------
    // HTTP parsing robustness
    // ------------------------------------------------------------------

    @Test
    void malformedRequestsGet400NotProcessed() throws Exception {
        DashboardServer server = start(new StubHandler());
        int port = server.getPort();
        assertEquals(400, statusOf(http(port, "GET /\r\nHost: x\r\n\r\n")));
        assertEquals(400, statusOf(http(port,
                "GET http://example.com/ HTTP/1.1\r\nHost: x\r\n\r\n")));
        assertEquals(400, statusOf(http(port, "GET / HTTP/1.1\r\n\r\n"))); // no Host
        assertEquals(400, statusOf(http(port,
                "GET / HTTP/1.1\r\nHost: x\r\n folded\r\n\r\n")));
        assertEquals(400, statusOf(http(port,
                "GET / HTTP/1.1\r\nHost: x\r\nBad Header: y\r\n\r\n")));
        assertEquals(400, statusOf(http(port,
                "POST /api/x HTTP/1.1\r\nHost: x\r\nContent-Length: nope\r\n\r\n")));
        assertEquals(400, statusOf(http(port,
                "POST /api/x HTTP/1.1\r\nHost: x\r\nContent-Length: -3\r\n\r\n")));
        assertEquals(400, statusOf(http(port,
                "POST /api/x HTTP/1.1\r\nHost: x\r\nContent-Length: 3\r\n"
                        + "content-length: 4\r\n\r\nabc")));
        assertEquals(413, statusOf(http(port,
                "POST /api/x HTTP/1.1\r\nHost: x\r\n"
                        + "Content-Length: 99999999\r\n\r\n")));
        assertEquals(400, statusOf(http(port,
                "POST /api/x HTTP/1.1\r\nHost: x\r\nContent-Length: 3\r\n"
                        + "Transfer-Encoding: chunked\r\n\r\n0\r\n\r\n")));
        assertEquals(501, statusOf(http(port,
                "POST /api/x HTTP/1.1\r\nHost: x\r\n"
                        + "Transfer-Encoding: gzip\r\n\r\n")));
        assertEquals(417, statusOf(http(port,
                "POST /api/x HTTP/1.1\r\nHost: x\r\nExpect: magic\r\n"
                        + "Content-Length: 0\r\n\r\n")));
    }

    @Test
    void oversizedHeadersGet431AndPartialHeaders400() throws Exception {
        DashboardServer server = start(new StubHandler());
        int port = server.getPort();
        StringBuilder big = new StringBuilder("GET / HTTP/1.1\r\nHost: x\r\nX-Big: ");
        for (int i = 0; i < 70000; i++) {
            big.append('a');
        }
        big.append("\r\n\r\n");
        assertEquals(431, statusOf(http(port, big.toString())));

        Socket socket = connect(port);
        socket.getOutputStream().write(
                "GET / HTTP/1.1\r\nHost: x".getBytes(StandardCharsets.UTF_8));
        socket.getOutputStream().flush();
        socket.shutdownOutput();
        assertEquals(400, statusOf(readAll(socket)));
    }

    @Test
    void chunkedBodyAndExpectContinue() throws Exception {
        DashboardServer server = start(new StubHandler());
        int port = server.getPort();
        String chunked = http(port,
                "POST /api/echo HTTP/1.1\r\nHost: x\r\n"
                        + "Transfer-Encoding: chunked\r\n\r\n"
                        + "5\r\nhello\r\n6;ext=1\r\n world\r\n0\r\nX-T: 1\r\n\r\n");
        assertEquals(200, statusOf(chunked));
        assertTrue(chunked.contains("body=[hello world]"), chunked);

        assertEquals(400, statusOf(http(port,
                "POST /api/echo HTTP/1.1\r\nHost: x\r\n"
                        + "Transfer-Encoding: chunked\r\n\r\nzz\r\nhello\r\n")));
        assertEquals(400, statusOf(http(port,
                "POST /api/echo HTTP/1.1\r\nHost: x\r\n"
                        + "Transfer-Encoding: chunked\r\n\r\n5\r\nhelloXX0\r\n\r\n")));
        // 8 hex digits above Integer.MAX_VALUE must be rejected, not
        // thrown out of the connection thread (fatal on Android).
        assertEquals(413, statusOf(http(port,
                "POST /api/echo HTTP/1.1\r\nHost: x\r\n"
                        + "Transfer-Encoding: chunked\r\n\r\nFFFFFFFF\r\nhello\r\n")));

        Socket socket = connect(port);
        OutputStream out = socket.getOutputStream();
        out.write(("POST /api/echo HTTP/1.1\r\nHost: x\r\n"
                + "Expect: 100-continue\r\nContent-Length: 4\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.flush();
        // Interim response must arrive before we send the body.
        byte[] interim = new byte[25];
        int got = 0;
        while (got < interim.length) {
            int read = socket.getInputStream().read(interim, got,
                    interim.length - got);
            if (read < 0) {
                break;
            }
            got += read;
        }
        assertTrue(new String(interim, StandardCharsets.UTF_8)
                .startsWith("HTTP/1.1 100"), new String(interim, StandardCharsets.UTF_8));
        out.write("body".getBytes(StandardCharsets.UTF_8));
        out.flush();
        String response = readAll(socket);
        assertEquals(200, statusOf(response));
        assertTrue(response.contains("body=[body]"), response);
    }

    @Test
    void crossSiteBrowserRequestsRefused() throws Exception {
        DashboardServer server = start(new StubHandler());
        int port = server.getPort();
        String host = "127.0.0.1:" + port;
        // A random website POSTing robot actions through the browser.
        assertEquals(403, statusOf(http(port,
                "POST /api/page/driverstation/opmodes/start HTTP/1.1\r\nHost: " + host + "\r\n"
                        + "Origin: http://evil.example\r\n"
                        + "Content-Length: 0\r\n\r\n")));
        assertEquals(403, statusOf(http(port,
                "GET /api/pages HTTP/1.1\r\nHost: " + host + "\r\n"
                        + "Sec-Fetch-Site: cross-site\r\n\r\n")));
        assertEquals(403, statusOf(http(port,
                "POST /api/x HTTP/1.1\r\nHost: " + host + "\r\n"
                        + "Origin: null\r\nContent-Length: 0\r\n\r\n")));
        // Same-origin browser and non-browser clients still work.
        assertEquals(200, statusOf(http(port,
                "POST /api/x HTTP/1.1\r\nHost: " + host + "\r\n"
                        + "Origin: http://" + host + "\r\n"
                        + "Content-Length: 0\r\n\r\n")));
        assertEquals(200, statusOf(http(port,
                "POST /api/x HTTP/1.1\r\nHost: " + host + "\r\n"
                        + "Content-Length: 0\r\n\r\n")));
    }

    // ------------------------------------------------------------------
    // WebSocket helpers
    // ------------------------------------------------------------------

    private static final String WS_KEY = "dGhlIHNhbXBsZSBub25jZQ==";

    private Socket wsConnect(int port) throws IOException {
        Socket socket = connect(port);
        OutputStream out = socket.getOutputStream();
        out.write(("GET /ws HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n"
                + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + WS_KEY + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.flush();
        String headers = readHeaders(socket);
        assertTrue(headers.startsWith("HTTP/1.1 101"), headers);
        // RFC 6455 example accept value for this key.
        assertTrue(headers.contains(
                "Sec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo="), headers);
        return socket;
    }

    private static String readHeaders(Socket socket) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        InputStream in = socket.getInputStream();
        int matched = 0;
        while (matched < 4) {
            int b = in.read();
            if (b < 0) {
                break;
            }
            all.write(b);
            if ((matched == 0 || matched == 2) && b == '\r') {
                matched++;
            } else if ((matched == 1 || matched == 3) && b == '\n') {
                matched++;
            } else {
                matched = b == '\r' ? 1 : 0;
            }
        }
        return new String(all.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void sendFrame(Socket socket, boolean fin, int opcode,
                                  byte[] payload, boolean masked) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write((fin ? 0x80 : 0) | opcode);
        int maskBit = masked ? 0x80 : 0;
        if (payload.length < 126) {
            frame.write(maskBit | payload.length);
        } else if (payload.length <= 0xFFFF) {
            frame.write(maskBit | 126);
            frame.write((payload.length >>> 8) & 0xFF);
            frame.write(payload.length & 0xFF);
        } else {
            frame.write(maskBit | 127);
            long length = payload.length;
            for (int shift = 56; shift >= 0; shift -= 8) {
                frame.write((int) ((length >>> shift) & 0xFF));
            }
        }
        if (masked) {
            byte[] mask = {1, 2, 3, 4};
            frame.write(mask);
            for (int i = 0; i < payload.length; i++) {
                frame.write(payload[i] ^ mask[i % 4]);
            }
        } else {
            frame.write(payload);
        }
        OutputStream out = socket.getOutputStream();
        out.write(frame.toByteArray());
        out.flush();
    }

    private static void sendText(Socket socket, String text) throws IOException {
        sendFrame(socket, true, 0x1, text.getBytes(StandardCharsets.UTF_8), true);
    }

    /** One server frame: [opcode, payload]. */
    private static Object[] readFrame(Socket socket) throws IOException {
        InputStream in = socket.getInputStream();
        int first = in.read();
        if (first < 0) {
            return null;
        }
        int second = in.read();
        if (second < 0) {
            return null;
        }
        long length = second & 0x7F;
        if (length == 126) {
            length = (in.read() << 8) | in.read();
        } else if (length == 127) {
            length = 0;
            for (int i = 0; i < 8; i++) {
                length = (length << 8) | in.read();
            }
        }
        byte[] payload = new byte[(int) length];
        int offset = 0;
        while (offset < payload.length) {
            int read = in.read(payload, offset, payload.length - offset);
            if (read < 0) {
                break;
            }
            offset += read;
        }
        return new Object[]{first & 0x0F, payload};
    }

    private static String readTextFrame(Socket socket) throws IOException {
        Object[] frame = readFrame(socket);
        assertNotNull(frame, "expected a frame, got EOF");
        assertEquals(0x1, frame[0]);
        return new String((byte[]) frame[1], StandardCharsets.UTF_8);
    }

    private static int readCloseCode(Socket socket) throws IOException {
        // Skip any queued text/ping frames until the close frame.
        for (int i = 0; i < 20; i++) {
            Object[] frame = readFrame(socket);
            if (frame == null) {
                fail("EOF before close frame");
            }
            if ((Integer) frame[0] == 0x8) {
                byte[] payload = (byte[]) frame[1];
                return payload.length >= 2
                        ? ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF) : -1;
            }
        }
        fail("no close frame");
        return -1;
    }

    // ------------------------------------------------------------------
    // WebSocket behavior
    // ------------------------------------------------------------------

    @Test
    void websocketRoundTripLargeFramesAndMultipleClients() throws Exception {
        StubHandler handler = new StubHandler();
        DashboardServer server = start(handler);
        Socket a = wsConnect(server.getPort());
        Socket b = wsConnect(server.getPort());
        assertEquals("hello", readTextFrame(a));
        assertEquals("hello", readTextFrame(b));
        assertEquals(2, server.clientCount());

        sendText(a, "{\"type\":\"x\"}");
        assertEquals("{\"type\":\"x\"}",
                handler.wsMessages.poll(5, TimeUnit.SECONDS));

        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 70000; i++) {
            big.append('x');
        }
        sendText(a, big.toString());
        String received = handler.wsMessages.poll(5, TimeUnit.SECONDS);
        assertNotNull(received);
        assertEquals(70000, received.length());

        server.broadcast(big.toString());
        assertEquals(70000, readTextFrame(a).length());
        assertEquals(70000, readTextFrame(b).length());

        // One client leaves; the other keeps receiving, and a fresh
        // connection (reconnect) is greeted again.
        a.close();
        long deadline = System.currentTimeMillis() + 5000;
        while (server.clientCount() != 1
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(1, server.clientCount());
        server.broadcast("still here");
        assertEquals("still here", readTextFrame(b));
        Socket c = wsConnect(server.getPort());
        assertEquals("hello", readTextFrame(c));
    }

    @Test
    void websocketHandshakeValidation() throws Exception {
        DashboardServer server = start(new StubHandler());
        int port = server.getPort();
        assertEquals(400, statusOf(http(port,
                "GET /ws HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\n"
                        + "Connection: Upgrade\r\n"
                        + "Sec-WebSocket-Key: not-base64!!\r\n"
                        + "Sec-WebSocket-Version: 13\r\n\r\n")));
        assertEquals(400, statusOf(http(port,
                "GET /ws HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\n"
                        + "Connection: Upgrade\r\n"
                        + "Sec-WebSocket-Key: " + WS_KEY + "\r\n"
                        + "Sec-WebSocket-Version: 12\r\n\r\n")));
        // Cross-site WebSocket (any website could otherwise read the
        // live telemetry stream and send page messages).
        assertEquals(403, statusOf(http(port,
                "GET /ws HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n"
                        + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                        + "Origin: http://evil.example\r\n"
                        + "Sec-WebSocket-Key: " + WS_KEY + "\r\n"
                        + "Sec-WebSocket-Version: 13\r\n\r\n")));
    }

    @Test
    void websocketProtocolViolationsCloseWith1002() throws Exception {
        StubHandler handler = new StubHandler();
        DashboardServer server = start(handler);
        int port = server.getPort();

        // Unmasked client frame.
        Socket s = wsConnect(port);
        readTextFrame(s);
        sendFrame(s, true, 0x1, "hi".getBytes(StandardCharsets.UTF_8), false);
        assertEquals(1002, readCloseCode(s));

        // RSV bit set.
        s = wsConnect(port);
        readTextFrame(s);
        s.getOutputStream().write(new byte[]{
                (byte) 0xC1, (byte) 0x80, 1, 2, 3, 4});
        s.getOutputStream().flush();
        assertEquals(1002, readCloseCode(s));

        // Unknown opcode.
        s = wsConnect(port);
        readTextFrame(s);
        sendFrame(s, true, 0x3, new byte[0], true);
        assertEquals(1002, readCloseCode(s));

        // Continuation without a started message.
        s = wsConnect(port);
        readTextFrame(s);
        sendFrame(s, true, 0x0, "x".getBytes(StandardCharsets.UTF_8), true);
        assertEquals(1002, readCloseCode(s));

        // Fragmented control frame.
        s = wsConnect(port);
        readTextFrame(s);
        sendFrame(s, false, 0x9, new byte[0], true);
        assertEquals(1002, readCloseCode(s));

        // Oversized control payload.
        s = wsConnect(port);
        readTextFrame(s);
        sendFrame(s, true, 0x9, new byte[126], true);
        assertEquals(1002, readCloseCode(s));

        // Non-minimal length encoding (126 form for 5 bytes).
        s = wsConnect(port);
        readTextFrame(s);
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write(0x81);
        frame.write(0x80 | 126);
        frame.write(0);
        frame.write(5);
        frame.write(new byte[]{1, 2, 3, 4});
        for (int i = 0; i < 5; i++) {
            frame.write('a' ^ (i % 4 + 1));
        }
        s.getOutputStream().write(frame.toByteArray());
        s.getOutputStream().flush();
        assertEquals(1002, readCloseCode(s));

        // Close with a 1-byte payload, and with reserved code 1006.
        s = wsConnect(port);
        readTextFrame(s);
        sendFrame(s, true, 0x8, new byte[]{0x03}, true);
        assertEquals(1002, readCloseCode(s));
        s = wsConnect(port);
        readTextFrame(s);
        sendFrame(s, true, 0x8, new byte[]{0x03, (byte) 0xEE}, true); // 1006
        assertEquals(1002, readCloseCode(s));
    }

    @Test
    void websocketFragmentationPingPongCloseAndUtf8() throws Exception {
        StubHandler handler = new StubHandler();
        DashboardServer server = start(handler);
        int port = server.getPort();

        Socket s = wsConnect(port);
        readTextFrame(s);
        sendFrame(s, false, 0x1, "hel".getBytes(StandardCharsets.UTF_8), true);
        // Control frames may interleave inside a fragmented message.
        sendFrame(s, true, 0x9, "pp".getBytes(StandardCharsets.UTF_8), true);
        Object[] pong = readFrame(s);
        assertNotNull(pong);
        assertEquals(0xA, pong[0]);
        assertEquals("pp", new String((byte[]) pong[1], StandardCharsets.UTF_8));
        sendFrame(s, true, 0x0, "lo".getBytes(StandardCharsets.UTF_8), true);
        assertEquals("hello", handler.wsMessages.poll(5, TimeUnit.SECONDS));

        // Clean close is echoed with the same payload.
        sendFrame(s, true, 0x8, new byte[]{0x03, (byte) 0xE8}, true); // 1000
        assertEquals(1000, readCloseCode(s));

        // Invalid UTF-8 in a text frame fails with 1007.
        s = wsConnect(port);
        readTextFrame(s);
        sendFrame(s, true, 0x1, new byte[]{(byte) 0xFF, (byte) 0xFE}, true);
        assertEquals(1007, readCloseCode(s));

        // A frame announcing more than the cap fails with 1009 without
        // the server waiting for the payload.
        s = wsConnect(port);
        readTextFrame(s);
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        header.write(0x81);
        header.write(0x80 | 127);
        long huge = 5L * 1024 * 1024;
        for (int shift = 56; shift >= 0; shift -= 8) {
            header.write((int) ((huge >>> shift) & 0xFF));
        }
        header.write(new byte[]{1, 2, 3, 4});
        s.getOutputStream().write(header.toByteArray());
        s.getOutputStream().flush();
        assertEquals(1009, readCloseCode(s));
    }

    @Test
    void slowClientDoesNotBlockBroadcastOrOthers() throws Exception {
        StubHandler handler = new StubHandler();
        DashboardServer server = start(handler);
        Socket slow = new Socket();
        slow.setReceiveBufferSize(8192);
        slow.connect(new java.net.InetSocketAddress("127.0.0.1", server.getPort()));
        slow.setSoTimeout(5000);
        sockets.add(slow);
        OutputStream out = slow.getOutputStream();
        out.write(("GET /ws HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\n"
                + "Connection: Upgrade\r\nSec-WebSocket-Key: " + WS_KEY + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.flush();
        readHeaders(slow);
        // Never read from `slow` again.

        Socket fast = wsConnect(server.getPort());
        assertEquals("hello", readTextFrame(fast));

        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 65536; i++) {
            big.append('y');
        }
        long started = System.currentTimeMillis();
        for (int i = 0; i < 200; i++) {
            server.broadcast(big.toString());
        }
        server.broadcast("marker");
        long elapsed = System.currentTimeMillis() - started;
        assertTrue(elapsed < 5000,
                "broadcast blocked on slow client for " + elapsed + "ms");

        // The fast client receives everything including the marker
        // (its queue may drop some snapshots if it lags, never block).
        boolean sawMarker = false;
        for (int i = 0; i < 210 && !sawMarker; i++) {
            sawMarker = "marker".equals(readTextFrame(fast));
        }
        assertTrue(sawMarker);
    }

    @Test
    void stopClosesClientsAndPortCanRestart() throws Exception {
        StubHandler handler = new StubHandler();
        DashboardServer server = start(handler);
        int port = server.getPort();
        Socket s = wsConnect(port);
        readTextFrame(s);
        server.stop();
        assertFalse(server.isRunning());
        assertEquals(0, server.clientCount());
        // Socket is closed by the server: EOF or reset on read.
        try {
            assertEquals(-1, s.getInputStream().read());
        } catch (IOException reset) {
            // Also fine.
        }
        server.start();
        // Ephemeral port 0 rebinds to a fresh port; it must serve again.
        assertEquals(200, statusOf(get(server.getPort(), "/api/pages")));
    }

    // ------------------------------------------------------------------
    // Json / Response / Assets / UtilDashboard
    // ------------------------------------------------------------------

    @Test
    void jsonEscapesScriptBreakoutAndHandlesCycles() {
        String quoted = Json.quote("</script><script>alert(1)</script>");
        assertFalse(quoted.contains("</script>"), quoted);
        assertEquals("</script><script>alert(1)</script>",
                Json.parseFlat("{\"x\":" + quoted + "}").get("x"));

        Map<String, Object> cyclic = new HashMap<String, Object>();
        cyclic.put("self", cyclic);
        cyclic.put("n", 3);
        String json = Json.stringify(cyclic);
        assertTrue(json.contains("\"self\":null"), json);
        assertTrue(Json.isValidJson(json), json);

        assertEquals("{\"null\":1}", Json.obj().put(null, 1).build());
        assertTrue(Json.isValidJson("{\"a\":[1,2.5e3,\"x\",true,null]}"));
        assertFalse(Json.isValidJson("{\"a\":1} garbage"));
        assertFalse(Json.isValidJson("{not json}"));
        assertFalse(Json.isValidJson("[1,]"));
        assertEquals(1.5, Json.getDouble("{\"x\":1.5}", "x", 0), 0.0);
        assertEquals(9.0, Json.getDouble("{\"x\":NaN}", "x", 9.0), 0.0);
    }

    @Test
    void responseRejectsHeaderInjectionAndBadStatus() {
        assertThrows(IllegalArgumentException.class, () ->
                Response.text("x").header("X-Test", "a\r\nInjected: 1"));
        assertThrows(IllegalArgumentException.class, () ->
                Response.redirect("/ok\r\nInjected: 1"));
        assertThrows(IllegalArgumentException.class, () ->
                new Response(999, Response.TEXT, "x"));
        assertThrows(IllegalArgumentException.class, () ->
                new Response(200, "text/plain\r\nInjected: 1", "x"));
    }

    @Test
    void assetsEscapeTitleAndGuardUrls() {
        String html = DashboardAssets.html(
                "</script><script>alert(1)</script>", "sub", "#fff");
        assertFalse(html.contains("</script><script>alert(1)"), html);
        String js = DashboardAssets.js();
        assertTrue(js.contains("function safeUrl"), "safeUrl guard present");
        assertTrue(js.contains("&#39;"), "esc() escapes single quotes");
    }

    @Test
    void utilDashboardValidationAndBroadcastQuoting() throws Exception {
        dashboard = new UtilDashboard();
        assertThrows(IllegalArgumentException.class, () -> dashboard.port(-1));
        assertThrows(IllegalArgumentException.class, () -> dashboard.port(70000));
        assertThrows(IllegalArgumentException.class,
                () -> dashboard.addPage(page("ws", null)));
        assertThrows(IllegalArgumentException.class,
                () -> dashboard.addPage(page("api", null)));

        dashboard.addPage(page("custom", null));
        dashboard.port(0).broadcastIntervalMs(0);
        dashboard.start();
        Socket s = wsConnect(dashboard.getPort());
        // Drain greeting frames until quiet.
        s.setSoTimeout(400);
        try {
            while (readFrame(s) != null) {
                // drain
            }
        } catch (IOException quiet) {
            // Timed out: drained.
        }
        s.setSoTimeout(5000);
        // Malformed JSON payload is quoted, not spliced into the envelope.
        dashboard.broadcast("note", "{not json}");
        String message = readTextFrame(s);
        assertTrue(Json.isValidJson(message), message);
        assertTrue(message.contains("\"payload\":\"{not json}\""), message);
        // App-level ping must not broadcast a pong to everyone.
        sendText(s, "{\"type\":\"ping\"}");
        dashboard.broadcast("note", "{\"ok\":true}");
        assertTrue(readTextFrame(s).contains("\"ok\":true"));
    }
}
