package com.rmsftc.utils.ftc.dashboard.pages;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Device-logcat subprocess handling, driven with /bin/sh stand-ins:
 * stderr draining, timeout + destroy, interrupt restore, and the
 * empty-vs-unavailable distinction.
 */
@EnabledOnOs({OS.LINUX, OS.MAC})
class LogcatDeviceTest {

    private static String[] sh(String script) {
        return new String[]{"/bin/sh", "-c", script};
    }

    @Test
    void emptySuccessIsEmptyListNotUnavailable() {
        List<String> lines = LogcatPage.runDeviceLogcat(sh("exit 0"), 5000);
        assertNotNull(lines);
        assertTrue(lines.isEmpty());
    }

    @Test
    void unavailableAndNonZeroExitAreNull() {
        assertNull(LogcatPage.runDeviceLogcat(
                new String[]{"/nonexistent/logcat-binary"}, 5000));
        assertNull(LogcatPage.runDeviceLogcat(sh("echo denied >&2; exit 1"), 5000));
    }

    @Test
    void stderrIsDrainedAndNotMixedIntoLines() {
        // ~200 KB of stderr: far more than a pipe buffer, so this
        // deadlocks if stderr is not drained concurrently.
        List<String> lines = LogcatPage.runDeviceLogcat(sh(
                "i=0; while [ $i -lt 5000 ]; do"
                        + " echo \"stderr noise line $i\" >&2; i=$((i+1)); done;"
                        + " echo real-line"), 10000);
        assertNotNull(lines);
        assertEquals(1, lines.size());
        assertEquals("real-line", lines.get(0));
    }

    @Test
    void stdoutIsCappedButStillDrained() {
        List<String> lines = LogcatPage.runDeviceLogcat(sh(
                "i=0; while [ $i -lt 1000 ]; do echo \"line $i\"; i=$((i+1)); done"),
                10000);
        assertNotNull(lines);
        assertEquals(200, lines.size());
        assertEquals("line 0", lines.get(0));
        assertEquals("line 199", lines.get(199));
    }

    @Test
    void timeoutDestroysProcessAndReturnsNull() {
        long start = System.nanoTime();
        List<String> lines = LogcatPage.runDeviceLogcat(sh("sleep 30"), 300);
        long elapsedMs = (System.nanoTime() - start) / 1000000;
        assertNull(lines);
        assertTrue(elapsedMs < 10000, "took " + elapsedMs + "ms");
    }

    @Test
    void interruptRestoresFlagAndReturnsNull() throws Exception {
        final List<?>[] result = new List<?>[1];
        final boolean[] interruptRestored = new boolean[1];
        Thread worker = new Thread(() -> {
            result[0] = LogcatPage.runDeviceLogcat(sh("sleep 30"), 30000);
            interruptRestored[0] = Thread.currentThread().isInterrupted();
        });
        worker.start();
        Thread.sleep(300);
        worker.interrupt();
        worker.join(10000);
        assertTrue(!worker.isAlive(), "worker hung after interrupt");
        assertNull(result[0]);
        assertTrue(interruptRestored[0], "interrupt flag was not restored");
    }
}
