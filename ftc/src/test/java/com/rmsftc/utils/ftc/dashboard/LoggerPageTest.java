package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.ftc.dashboard.logger.LoggerPage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LoggerPage replaces the old LogDownloadServer: same job (list /
 * download log files, traversal rejected), now as a dashboard page
 * answering {@link Request}s instead of owning a socket.
 */
class LoggerPageTest {

    private static Request request(String method, String path) {
        return new Request(method, path, Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(), "");
    }

    private static Request request(String method, String path, String name) {
        Map<String, String> query = new HashMap<>();
        query.put("name", name);
        return new Request(method, path, query,
                Collections.<String, String>emptyMap(), "");
    }

    @Test
    void listsOnlyFilesDirectlyInsideDirectory(@TempDir File dir)
            throws Exception {
        Files.write(new File(dir, "2026-12-15_213704_RedAuto.log").toPath(),
                "log line one\n".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "values.csv").toPath(),
                "timestamp_ms,name,value\n".getBytes(StandardCharsets.UTF_8));
        File subdir = new File(dir, "nested");
        assertTrue(subdir.mkdir());
        Files.write(new File(subdir, "hidden.log").toPath(),
                "nested\n".getBytes(StandardCharsets.UTF_8));

        LoggerPage page = new LoggerPage(dir);
        assertEquals("logger", page.id());

        String json = page.listJson();
        assertTrue(json.contains("2026-12-15_213704_RedAuto.log"), json);
        assertTrue(json.contains("values.csv"), json);
        assertTrue(json.contains("/api/page/logger/download?name=values.csv"), json);
        assertFalse(json.contains("hidden.log"), json);
        assertFalse(json.contains("\"nested\""), json);

        Response data = page.onApi(request("GET", "/data"));
        assertEquals(200, data.status());
        assertTrue(data.body().contains("values.csv"), data.body());
    }

    @Test
    void downloadsFileInsideDirectory(@TempDir File dir) throws Exception {
        File log = new File(dir, "match.log");
        Files.write(log.toPath(),
                "hello logs\n".getBytes(StandardCharsets.UTF_8));

        LoggerPage page = new LoggerPage(dir);
        assertNotNull(page.resolveFile("match.log"));
        assertEquals("hello logs\n", new String(
                Files.readAllBytes(page.resolveFile("match.log").toPath()),
                StandardCharsets.UTF_8));

        Response download = page.onApi(request("GET", "/download", "match.log"));
        assertEquals(200, download.status());
        assertTrue(download.body().contains("hello logs"), download.body());

        // The download/<file> path form works too.
        assertEquals(200,
                page.onApi(request("GET", "/download/match.log")).status());
        // Missing files are a plain 404.
        assertEquals(404,
                page.onApi(request("GET", "/download", "nope.log")).status());
    }

    @Test
    void rejectsPathTraversal(@TempDir File dir) throws Exception {
        File secret = new File(dir.getParentFile(), "secret-outside.txt");
        Files.write(secret.toPath(),
                "secret\n".getBytes(StandardCharsets.UTF_8));
        try {
            LoggerPage page = new LoggerPage(dir);
            String[] attacks = {
                    "../secret-outside.txt",
                    "..\\secret-outside.txt",
                    "nested/../../secret-outside.txt",
                    "/etc/passwd",
                    "..",
                    "",
            };
            for (String attack : attacks) {
                assertNull(page.resolveFile(attack), attack);
                assertEquals(404, page.onApi(
                        request("GET", "/download", attack)).status(), attack);
                assertEquals(404, page.onApi(
                        request("POST", "/delete", attack)).status(), attack);
            }
            assertTrue(secret.isFile(), "outside file must survive");
        } finally {
            Files.deleteIfExists(secret.toPath());
        }
    }

    @Test
    void deletesFileInsideDirectory(@TempDir File dir) throws Exception {
        File log = new File(dir, "old.log");
        Files.write(log.toPath(), "old\n".getBytes(StandardCharsets.UTF_8));

        LoggerPage page = new LoggerPage(dir);
        // GET must not delete; only POST does.
        assertEquals(404,
                page.onApi(request("GET", "/delete", "old.log")).status());
        assertTrue(log.isFile());

        Response deleted = page.onApi(request("POST", "/delete", "old.log"));
        assertEquals(200, deleted.status());
        assertFalse(log.exists());
        assertFalse(deleted.body().contains("old.log"), deleted.body());
    }

    @Test
    void percentNameIsNotDecodedTwice(@TempDir File dir) throws Exception {
        Files.write(new File(dir, "%41.log").toPath(), "pct\n".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "A.log").toPath(), "a\n".getBytes(StandardCharsets.UTF_8));
        LoggerPage page = new LoggerPage(dir);
        // Server already decoded %2541.log -> %41.log; page must not decode again.
        assertEquals(200, page.onApi(request("POST", "/delete", "%41.log")).status());
        assertFalse(new File(dir, "%41.log").exists());
        assertTrue(new File(dir, "A.log").isFile());
    }

    @Test
    void looseRoutesAre404(@TempDir File dir) throws Exception {
        Files.write(new File(dir, "x.log").toPath(), "x\n".getBytes(StandardCharsets.UTF_8));
        LoggerPage page = new LoggerPage(dir);
        assertEquals(404, page.onApi(request("GET", "/bogus/download/x.log")).status());
        assertEquals(404, page.onApi(request("GET", "/download/x.log/extra")).status());
        assertEquals(404, page.onApi(request("POST", "/data/delete", "x.log")).status());
        assertTrue(new File(dir, "x.log").isFile());
    }

    @Test
    void unknownRouteIs404(@TempDir File dir) {
        LoggerPage page = new LoggerPage(dir);
        assertEquals(404, page.onApi(request("GET", "/bogus")).status());
    }
}
