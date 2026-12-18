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

    private static Request viewRequest(String name, String... params) {
        Map<String, String> query = new HashMap<>();
        query.put("name", name);
        for (int i = 0; i + 1 < params.length; i += 2) {
            query.put(params[i], params[i + 1]);
        }
        return new Request("GET", "/view", query,
                Collections.<String, String>emptyMap(), "");
    }

    private static String numberedLog(int lines) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines; i++) {
            sb.append("2026-12-17 18:00:00.000 [INFO] [UTILITY] Sim: line ")
                    .append(i).append('\n');
        }
        return sb.toString();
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

    @Test
    void viewReturnsWholeSmallFile(@TempDir File dir) throws Exception {
        Files.write(new File(dir, "match.log").toPath(),
                numberedLog(3).getBytes(StandardCharsets.UTF_8));
        LoggerPage page = new LoggerPage(dir);

        Response view = page.onApi(viewRequest("match.log"));
        assertEquals(200, view.status());
        assertTrue(view.body().contains("\"start\":0"), view.body());
        assertTrue(view.body().contains("\"eof\":true"), view.body());
        assertTrue(view.body().contains("line 0"), view.body());
        assertTrue(view.body().contains("line 2"), view.body());

        // The view/<file> path form works too; missing files 404.
        assertEquals(200, page.onApi(request("GET", "/view/match.log")).status());
        assertEquals(404, page.onApi(viewRequest("nope.log")).status());
        // View is read-only: POST is not a route.
        assertEquals(404, page.onApi(request("POST", "/view", "match.log")).status());
    }

    @Test
    void viewTailIsCappedAndLineAligned(@TempDir File dir) throws Exception {
        String content = numberedLog(20000); // ~1.1 MB
        Files.write(new File(dir, "big.log").toPath(),
                content.getBytes(StandardCharsets.UTF_8));
        LoggerPage page = new LoggerPage(dir);

        Response view = page.onApi(viewRequest("big.log"));
        assertEquals(200, view.status());
        // Tail only: newest line present, oldest absent, start > 0.
        assertTrue(view.body().contains("line 19999"), "tail has newest");
        assertFalse(view.body().contains("line 0\\n"), "tail drops oldest");
        assertFalse(view.body().contains("\"start\":0"), view.body());
        assertTrue(view.body().contains("\"eof\":true"), view.body());
        // Chunk cap: an oversized limit is clamped, not honored.
        Response capped = page.onApi(viewRequest("big.log",
                "limit", "999999999"));
        assertTrue(capped.body().length()
                        < LoggerPage.MAX_VIEW_BYTES + 65536,
                "chunk capped, got " + capped.body().length());
        // Line alignment: text starts at a line start, not mid-line.
        int textAt = capped.body().indexOf("\"text\":\"");
        assertTrue(capped.body().substring(textAt)
                .startsWith("\"text\":\"2026-12-17"), capped.body()
                .substring(textAt, Math.min(textAt + 80, capped.body().length())));
    }

    @Test
    void viewOffsetFollowsAndBeforeLoadsEarlier(@TempDir File dir)
            throws Exception {
        String content = numberedLog(100);
        File log = new File(dir, "match.log");
        Files.write(log.toPath(), content.getBytes(StandardCharsets.UTF_8));
        LoggerPage page = new LoggerPage(dir);
        long size = log.length();

        // Forward from a byte offset (follow): exact bytes, eof at end.
        int mid = content.indexOf("line 50");
        int lineStart = content.lastIndexOf('\n', mid) + 1;
        Response fwd = page.onApi(viewRequest("match.log",
                "offset", String.valueOf(lineStart)));
        assertEquals(200, fwd.status());
        assertTrue(fwd.body().contains("line 50"), fwd.body());
        assertTrue(fwd.body().contains("\"end\":" + size), fwd.body());
        assertTrue(fwd.body().contains("\"reset\":false"), fwd.body());

        // Nothing new yet: empty text, still eof, no reset.
        Response idle = page.onApi(viewRequest("match.log",
                "offset", String.valueOf(size)));
        assertTrue(idle.body().contains("\"text\":\"\""), idle.body());
        assertTrue(idle.body().contains("\"reset\":false"), idle.body());

        // Offset past the end = rotated/truncated: reset signalled.
        Response reset = page.onApi(viewRequest("match.log",
                "offset", String.valueOf(size + 1000)));
        assertTrue(reset.body().contains("\"reset\":true"), reset.body());

        // Backward chunk ending at an offset (load earlier).
        Response back = page.onApi(viewRequest("match.log",
                "before", String.valueOf(lineStart), "limit", "400"));
        assertEquals(200, back.status());
        assertTrue(back.body().contains("line 49"), back.body());
        assertFalse(back.body().contains("line 50"), back.body());
        assertTrue(back.body().contains("\"end\":" + lineStart), back.body());
    }

    @Test
    void viewRejectsTraversalAndBadParams(@TempDir File dir)
            throws Exception {
        Files.write(new File(dir, "x.log").toPath(),
                numberedLog(5).getBytes(StandardCharsets.UTF_8));
        LoggerPage page = new LoggerPage(dir);
        assertEquals(404, page.onApi(viewRequest("../x.log")).status());
        assertEquals(404, page.onApi(
                request("GET", "/view/x.log/extra")).status());
        // Garbage range params fall back instead of failing.
        Response view = page.onApi(viewRequest("x.log",
                "offset", "banana", "limit", "-5"));
        assertEquals(200, view.status());
        assertTrue(view.body().contains("line 0"), view.body());
        // Empty file views as empty text at eof.
        Files.write(new File(dir, "empty.log").toPath(), new byte[0]);
        Response empty = page.onApi(viewRequest("empty.log"));
        assertEquals(200, empty.status());
        assertTrue(empty.body().contains("\"text\":\"\""), empty.body());
        assertTrue(empty.body().contains("\"eof\":true"), empty.body());
    }

    @Test
    void exactNamesDotDotNamesHeadAndSymlinkListing(@TempDir File dir)
            throws Exception {
        Files.write(new File(dir, "a..b.log").toPath(),
                "dots\n".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "a.log").toPath(),
                "plain\n".getBytes(StandardCharsets.UTF_8));
        LoggerPage page = new LoggerPage(dir);

        // ".." inside a plain filename is not traversal.
        assertNotNull(page.resolveFile("a..b.log"));
        assertEquals(200, page.onApi(request("GET", "/view", "a..b.log"))
                .status());
        // No trimming: " a.log " is a different (missing) file,
        // never an alias for a.log.
        assertEquals(" a.log ", page.resolveFile(" a.log ").getName());
        assertEquals(404, page.onApi(request("GET", "/view", " a.log "))
                .status());
        assertNull(page.resolveFile(".."));
        assertNull(page.resolveFile("../a.log"));
        // HEAD view answers like GET (body suppressed by server).
        assertEquals(200, page.onApi(request("HEAD", "/view", "a.log"))
                .status());

        // Symlink escaping the directory: not listed, not served.
        File outside = File.createTempFile("logger-outside", ".log");
        try {
            Files.write(outside.toPath(),
                    "secret\n".getBytes(StandardCharsets.UTF_8));
            try {
                Files.createSymbolicLink(
                        new File(dir, "escape.log").toPath(),
                        outside.toPath());
            } catch (UnsupportedOperationException
                    | java.io.IOException e) {
                return; // filesystem cannot symlink; nothing to check
            }
            assertFalse(page.listJson().contains("escape.log"),
                    page.listJson());
            assertNull(page.resolveFile("escape.log"));
        } finally {
            outside.delete();
        }
    }
}
