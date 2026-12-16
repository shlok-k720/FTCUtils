package com.rmsftc.utils.logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RingBufferCrashTest {

    enum ModuleType implements LogType {
        CMD1;
        @Override public String label() { return name(); }
    }

    @AfterEach
    void tearDown() {
        CrashCapture.uninstall();
        Logger.reset();
    }

    @Test
    void ringBufferCapturesPreFilterDebugAndEvictsOldest() {
        List<String> events = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> events.add(data));
        Logger.enableRingBuffer(5);
        for (int i = 0; i < 8; i++) {
            // CMD1 debug is filtered from sinks by default...
            Logger.debug(ModuleType.CMD1, "Scheduler", "tick " + i);
        }
        assertTrue(events.isEmpty(), "filtered from sinks");
        List<String> lines = Logger.ringBufferLines();
        assertEquals(5, lines.size(), "...but the last 5 survive in the ring");
        assertTrue(lines.get(0).contains("tick 3"), lines.get(0));
        assertTrue(lines.get(4).contains("[DEBUG] [CMD1] Scheduler: tick 7"),
                lines.get(4));
    }

    @Test
    void dumpOnErrorEmitsRunUpOnce() {
        List<String> events = new ArrayList<>();
        Logger.attachSink((type, level, caption, data) ->
                events.add(caption + ": " + data));
        Logger.setRingBufferAutoDump(true);
        assertTrue(Logger.isRingBufferEnabled(),
                "auto-dump enables capture");
        for (int i = 0; i < 600; i++) {
            Logger.debug(ModuleType.CMD1, "Scheduler", "tick " + i);
        }
        Logger.error("Shooter", "jam became a fault");
        // 1 error + 500 ring lines (capacity), oldest 100 evicted.
        assertEquals(501, events.size());
        assertEquals("Shooter: jam became a fault", events.get(0));
        assertTrue(events.get(1).startsWith("RingBuffer: "), events.get(1));
        assertTrue(events.get(1).contains("tick 100"), events.get(1));
        assertTrue(events.get(500).contains("tick 599"), events.get(500));

        // A second error does not re-dump the same run-up.
        Logger.error("Shooter", "still jammed");
        assertEquals(502, events.size());

        // Manual dump returns only what is new.
        Logger.debug(ModuleType.CMD1, "Scheduler", "tick 600");
        List<String> dumped = Logger.dumpRingBuffer();
        assertEquals(1, dumped.size());
        assertTrue(dumped.get(0).contains("tick 600"));
    }

    @Test
    void crashMidMatchLogsStackAndLastLinesThenChains(@TempDir File dir)
            throws Exception {
        // Async file sink: the crash flush must drain its queue.
        FileLogSystem fileLog = FileLogSystem.forSession(dir,
                LogSession.builder("RedAuto").batteryVoltage(12.9).build(),
                new LogFileOptions().asyncQueueCapacity(1024));
        Logger.attachLogger(fileLog);
        List<String> telemetry = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) ->
                telemetry.add(caption + ": " + data));

        AtomicReference<Throwable> chained = new AtomicReference<>();
        Thread.UncaughtExceptionHandler previous =
                (thread, error) -> chained.set(error);
        Thread.UncaughtExceptionHandler original =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(previous);
        try {
            CrashCapture.install(50);
            assertTrue(CrashCapture.isInstalled());
            assertSame(previous, CrashCapture.getPreviousHandler());
            assertTrue(Logger.isRingBufferEnabled(),
                    "install enables the ring buffer");

            // Match running: verbose module debug (filtered), then boom.
            for (int i = 0; i < 20; i++) {
                Logger.debug(ModuleType.CMD1, "Scheduler", "tick " + i);
            }
            Logger.info("Auto", "scoring cycle 3");
            IllegalStateException boom =
                    new IllegalStateException("shooter encoder unplugged");
            Thread.getDefaultUncaughtExceptionHandler()
                    .uncaughtException(new Thread("OpMode"), boom);

            assertSame(boom, chained.get(),
                    "previous handler still gets the crash");
        } finally {
            CrashCapture.uninstall();
            Thread.setDefaultUncaughtExceptionHandler(original);
        }
        assertFalse(CrashCapture.isInstalled());
        fileLog.close();

        String log = new String(Files.readAllBytes(fileLog.getFile().toPath()),
                StandardCharsets.UTF_8);
        assertTrue(log.contains("# opMode: RedAuto"), "session header");
        assertTrue(log.contains("[ERROR] [UTILITY] Crash: "
                + "Uncaught exception in thread 'OpMode'"), log);
        assertTrue(log.contains("java.lang.IllegalStateException: "
                + "shooter encoder unplugged"), "stack trace in file");
        assertTrue(log.contains("RingBuffer:"), "last-lines dump in file");
        assertTrue(log.contains("tick 19"),
                "filtered DEBUG run-up survived to the dump");
        assertTrue(log.contains("scoring cycle 3"));
        assertEquals(0, fileLog.getDroppedCount());
    }

    @Test
    void installIsIdempotentAndUninstallRestores() {
        Thread.UncaughtExceptionHandler original =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.UncaughtExceptionHandler previous = (thread, error) -> {};
        Thread.setDefaultUncaughtExceptionHandler(previous);
        try {
            CrashCapture.install();
            Thread.UncaughtExceptionHandler ours =
                    Thread.getDefaultUncaughtExceptionHandler();
            CrashCapture.install(10); // must not chain to itself
            assertSame(ours, Thread.getDefaultUncaughtExceptionHandler());
            assertSame(previous, CrashCapture.getPreviousHandler());
            assertTrue(CrashCapture.uninstall());
            assertSame(previous, Thread.getDefaultUncaughtExceptionHandler());
            assertFalse(CrashCapture.uninstall(), "second uninstall no-ops");
        } finally {
            CrashCapture.uninstall();
            Thread.setDefaultUncaughtExceptionHandler(original);
        }
    }

    @Test
    void ringBufferStandaloneAsSink() {
        LogRingBuffer ring = new LogRingBuffer(3);
        Logger.attachLogger(ring);
        Logger.info("c", "one");
        Logger.warn(ModuleType.CMD1, "c", "two");
        assertEquals(2, ring.size());
        assertEquals("two", ring.entries().get(1).getData());
        assertEquals(1, ring.lastLines(1).size());
        ring.clear();
        assertEquals(0, ring.size());
    }
}
