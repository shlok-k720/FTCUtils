package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The logcat process reader, driven with /bin/sh stand-ins:
 * streaming, header skipping, stderr draining, restart after
 * exit, detach killing the process, and the unavailable source
 * when there is no logcat binary.
 */
@EnabledOnOs({OS.LINUX, OS.MAC})
class LogcatDeviceTest {

    private static LogcatPage fake(int capacity, String script) {
        return new LogcatPage(capacity, "/bin/sh", "-c", script);
    }

    private static void awaitLines(LogcatPage page, int count)
            throws Exception {
        long deadline = System.currentTimeMillis() + 10000;
        while (page.snapshot().size() < count
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(25);
        }
        assertTrue(page.snapshot().size() >= count,
                "wanted " + count + " lines, got " + page.snapshot());
    }

    private static Response data(LogcatPage page) {
        return page.onApi(new Request("GET", "/data",
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(), ""));
    }

    @Test
    void streamsLinesAndSkipsBufferHeaders() throws Exception {
        LogcatPage page = fake(10,
                "echo '--------- beginning of main';"
                + " echo '12-17 21:00:00.100  1234  1300 I RobotCore: up';"
                + " echo '--------- beginning of system';"
                + " echo '12-17 21:00:00.200  1234  1300 E AndroidRuntime: boom';"
                + " exec sleep 30");
        try {
            awaitLines(page, 2);
            List<String> lines = page.snapshot();
            assertEquals(2, lines.size(), lines.toString());
            assertTrue(lines.get(1).contains("E AndroidRuntime: boom"),
                    lines.toString());
            assertTrue(data(page).body()
                    .contains("\"source\":\"logcat\""));
        } finally {
            page.onDetach();
        }
    }

    @Test
    void unavailableWhenNoLogcatBinary() throws Exception {
        LogcatPage page = new LogcatPage(10, "/nonexistent/logcat-binary");
        try {
            Thread.sleep(300);
            assertFalse(page.isConnected());
            assertTrue(page.snapshot().isEmpty());
            assertTrue(data(page).body()
                    .contains("\"source\":\"unavailable\""),
                    data(page).body());
        } finally {
            page.onDetach();
        }
    }

    @Test
    void stderrIsDrainedAndNotMixedIntoLines() throws Exception {
        // ~200 KB of stderr: far more than a pipe buffer, so this
        // deadlocks if stderr is not drained concurrently.
        LogcatPage page = fake(10,
                "i=0; while [ $i -lt 5000 ]; do"
                        + " echo \"stderr noise line $i\" >&2;"
                        + " i=$((i+1)); done;"
                        + " echo '12-17 21:00:00.100  1234  1300 I Tag: real-line';"
                        + " exec sleep 30");
        try {
            awaitLines(page, 1);
            assertEquals(1, page.snapshot().size());
            assertTrue(page.snapshot().get(0).contains("real-line"));
        } finally {
            page.onDetach();
        }
    }

    @Test
    void restartsAfterProcessExits() throws Exception {
        // Prints one line and exits; the reader restarts it with
        // backoff, so the same line arrives again.
        LogcatPage page = fake(10,
                "echo '12-17 21:00:00.100  1234  1300 I Tag: again'");
        try {
            awaitLines(page, 2);
            assertTrue(page.snapshot().get(0).contains("again"));
            assertTrue(page.snapshot().get(1).contains("again"));
        } finally {
            page.onDetach();
        }
    }

    @Test
    void detachStopsTheStream() throws Exception {
        LogcatPage page = fake(1000,
                "i=0; while true; do"
                        + " echo \"12-17 21:00:00.100  1234  1300 I Tag: line $i\";"
                        + " i=$((i+1)); sleep 0.05; done");
        try {
            awaitLines(page, 3);
        } finally {
            page.onDetach();
        }
        int stoppedAt = page.snapshot().size();
        Thread.sleep(400);
        assertEquals(stoppedAt, page.snapshot().size(),
                "lines kept arriving after detach: " + page.snapshot());
    }
}
