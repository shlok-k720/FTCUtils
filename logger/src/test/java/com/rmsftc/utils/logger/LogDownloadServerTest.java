package com.rmsftc.utils.logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HTTP exchange tests run over in-memory streams (the handler is
 * stream-based) so they need no sockets; the socket accept loop is
 * covered by the start/stop lifecycle test.
 */
class LogDownloadServerTest {

    private LogDownloadServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop();
        }
        Logger.reset();
    }

    /** One raw HTTP request through the handler; returns the response. */
    private String request(LogDownloadServer target, String method, String path)
            throws Exception {
        ByteArrayInputStream in = new ByteArrayInputStream(
                (method + " " + path + " HTTP/1.1\r\n"
                        + "Host: localhost\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        target.handle(in, out);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    void defaultPortIs20373(@TempDir File dir) {
        assertEquals(20373, LogDownloadServer.DEFAULT_PORT);
        server = new LogDownloadServer(dir);
        assertEquals(20373, server.getPort());
        assertFalse(server.isRunning(), "default off until start()");
    }

    @Test
    void servesIndexAndDownloadsOnlyInsideDirectory(@TempDir File dir)
            throws Exception {
        Files.write(new File(dir, "2026-12-15_213704_RedAuto.log").toPath(),
                "log line one\nlog line two\n".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "values.csv").toPath(),
                "timestamp_ms,name,value\n".getBytes(StandardCharsets.UTF_8));
        File secret = new File(dir.getParentFile(), "secret-outside.txt");
        Files.write(secret.toPath(), "secret".getBytes(StandardCharsets.UTF_8));

        server = new LogDownloadServer(dir, 0);
        assertFalse(server.isRunning(), "default off until start()");

        String index = request(server, "GET", "/");
        assertTrue(index.startsWith("HTTP/1.1 200"), index);
        assertTrue(index.contains("2026-12-15_213704_RedAuto.log"));
        assertTrue(index.contains("values.csv"));
        assertFalse(index.contains("secret-outside"));

        String download = request(server, "GET",
                "/2026-12-15_213704_RedAuto.log");
        assertTrue(download.startsWith("HTTP/1.1 200"), download);
        assertTrue(download.contains("Content-Disposition: attachment"));
        assertTrue(download.contains("log line one\nlog line two"));

        String head = request(server, "HEAD", "/values.csv");
        assertTrue(head.startsWith("HTTP/1.1 200"), head);
        assertFalse(head.contains("timestamp_ms,name,value"),
                "HEAD has no body");

        String missing = request(server, "GET", "/nope.log");
        assertTrue(missing.startsWith("HTTP/1.1 404"), missing);

        // Path traversal, raw and encoded, never leaves the directory.
        for (String path : new String[]{
                "/../secret-outside.txt",
                "/%2e%2e%2fsecret-outside.txt",
                "/..%2fsecret-outside.txt",
                "/subdir/../../secret-outside.txt"}) {
            String response = request(server, "GET", path);
            assertTrue(response.startsWith("HTTP/1.1 404"),
                    path + " -> " + response.substring(
                            0, Math.min(40, response.length())));
            assertFalse(response.endsWith("secret"), path + " leaked");
        }

        String post = request(server, "POST", "/values.csv");
        assertTrue(post.startsWith("HTTP/1.1 405"), post);
    }

    @Test
    void accessTokenGatesDownloads(@TempDir File dir) throws Exception {
        Files.write(new File(dir, "a.log").toPath(),
                "hello".getBytes(StandardCharsets.UTF_8));
        server = new LogDownloadServer(dir, 0);
        server.setAccessToken("pit-pass");

        assertTrue(request(server, "GET", "/a.log")
                .startsWith("HTTP/1.1 403"));
        assertTrue(request(server, "GET", "/a.log?token=wrong")
                .startsWith("HTTP/1.1 403"));
        String ok = request(server, "GET", "/a.log?token=pit-pass");
        assertTrue(ok.startsWith("HTTP/1.1 200"), ok);
        assertTrue(ok.endsWith("hello"), ok);
        // Index links carry the token so clicking through works.
        String index = request(server, "GET", "/?token=pit-pass");
        assertTrue(index.contains("/a.log?token=pit-pass"), index);
    }

    @Test
    void startStopLifecycle(@TempDir File dir) throws Exception {
        server = new LogDownloadServer(dir, 0);
        assertFalse(server.isRunning());
        server.start();
        assertTrue(server.isRunning());
        assertTrue(server.getPort() > 0, "ephemeral port bound");
        server.start(); // idempotent
        assertTrue(server.isRunning());
        server.stop();
        assertFalse(server.isRunning());
        server.stop(); // idempotent
    }
}
