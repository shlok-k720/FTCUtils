package com.rmsftc.utils.logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileRotationAsyncTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    private static String pad(String base, int length) {
        StringBuilder out = new StringBuilder(base);
        while (out.length() < length) {
            out.append('.');
        }
        return out.toString();
    }

    private static List<String> read(File file) throws Exception {
        return Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
    }

    @Test
    void sessionFileHasHeaderAndTimestampedOpModeName(@TempDir File dir)
            throws Exception {
        LogSession session = LogSession.builder("Red Auto! (playoffs)")
                .startedAtMs(1_765_844_224_123L)
                .batteryVoltage(13.024)
                .version("ftcSdk", "12.0.0")
                .version("app", "1.4.2")
                .detail("alliance", "RED")
                .build();
        FileLogSystem sink = FileLogSystem.forSession(dir, session);
        Logger.attachLogger(sink);
        Logger.info("Auto", "started");
        sink.close();

        assertTrue(sink.getFile().getName().matches(
                "\\d{4}-\\d{2}-\\d{2}_\\d{6}_Red_Auto_playoffs\\.log"),
                sink.getFile().getName());
        List<String> lines = read(sink.getFile());
        assertEquals("# FTCUtils log session", lines.get(0));
        assertTrue(lines.get(1).startsWith("# started: "), lines.get(1));
        assertEquals("# opMode: Red Auto! (playoffs)", lines.get(2));
        assertEquals("# batteryVoltage: 13.02 V", lines.get(3));
        assertEquals("# version.ftcSdk: 12.0.0", lines.get(4));
        assertEquals("# version.app: 1.4.2", lines.get(5));
        assertEquals("# alliance: RED", lines.get(6));
        assertTrue(lines.get(7).contains("[INFO] [UTILITY] Auto: started"));
    }

    @Test
    void sanitizeFileComponent() {
        assertEquals("RedAuto", LogSession.sanitizeFileComponent("RedAuto"));
        assertEquals("a_b_c", LogSession.sanitizeFileComponent("a/b\\c"));
        assertEquals("OpMode", LogSession.sanitizeFileComponent("!!!"));
        assertEquals("OpMode", LogSession.sanitizeFileComponent(""));
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            longName.append('x');
        }
        assertEquals(64, LogSession.sanitizeFileComponent(
                longName.toString()).length());
    }

    @Test
    void rotationCapsSizeAndDeletesOldest(@TempDir File dir) throws Exception {
        File file = new File(dir, "robot.log");
        FileLogSystem sink = new FileLogSystem(file, new LogFileOptions()
                .maxFileBytes(400).maxFiles(3));
        for (int i = 0; i < 40; i++) {
            sink.log("cap", pad("line-" + i, 60), i);
        }
        sink.close();

        assertTrue(file.exists());
        assertTrue(new File(dir, "robot.log.1").exists());
        assertTrue(new File(dir, "robot.log.2").exists());
        assertFalse(new File(dir, "robot.log.3").exists(),
                "oldest rotation deleted past maxFiles");
        List<String> current = read(file);
        assertTrue(current.get(current.size() - 1).contains("line-39"),
                "newest line is in the current file");
        long retained = current.size()
                + read(new File(dir, "robot.log.1")).size()
                + read(new File(dir, "robot.log.2")).size();
        assertTrue(retained < 40, "rotation dropped old lines: " + retained);
        assertTrue(file.length() <= 400 + 120,
                "current file near cap: " + file.length());
        assertEquals(0, sink.getFailureCount());
    }

    @Test
    void sessionPruningDeletesOldestPastCountAndTotal(@TempDir File dir)
            throws Exception {
        // A season of old session logs, oldest first.
        for (int i = 0; i < 6; i++) {
            File old = new File(dir, "2026-12-0" + (i + 1) + "_100000_Old.log");
            Files.write(old.toPath(), pad("old", 500).getBytes(StandardCharsets.UTF_8));
            assertTrue(old.setLastModified(1_000_000L + i * 1000));
        }
        FileLogSystem sink = FileLogSystem.forSession(dir,
                new LogSession("NewAuto"),
                new LogFileOptions().maxFiles(3));
        sink.close();
        File[] logs = dir.listFiles((d, name) -> name.endsWith(".log"));
        assertEquals(3, logs.length, "kept newest 3 including current");
        assertFalse(new File(dir, "2026-12-01_100000_Old.log").exists());
        assertTrue(sink.getFile().exists(), "current file never pruned");

        // Total-size cap: 500-byte files, cap 1200 -> at most 2 old + new.
        FileLogSystem second = FileLogSystem.forSession(dir,
                LogSession.builder("SecondAuto")
                        .startedAtMs(System.currentTimeMillis() + 60_000).build(),
                new LogFileOptions().maxTotalBytes(1200));
        second.close();
        long total = 0;
        for (File log : dir.listFiles((d, name) -> name.endsWith(".log"))) {
            total += log.length();
        }
        assertTrue(total <= 1200 + second.getFile().length(),
                "total pruned toward cap, was " + total);
    }

    @Test
    void asyncWritesBatchAndCloseDrains(@TempDir File dir) throws Exception {
        File file = new File(dir, "async.log");
        FileLogSystem sink = new FileLogSystem(file, new LogFileOptions()
                .asyncQueueCapacity(1024).batchSize(16));
        for (int i = 0; i < 500; i++) {
            sink.log("cap", "line-" + i, i);
        }
        sink.flush();
        assertEquals(500, read(file).size(), "flush drains the queue");
        for (int i = 500; i < 600; i++) {
            sink.log("cap", "line-" + i, i);
        }
        sink.close();
        List<String> lines = read(file);
        assertEquals(600, lines.size(), "close drains the queue");
        assertTrue(lines.get(599).contains("line-599"));
        assertEquals(0, sink.getDroppedCount());
        assertEquals(0, sink.getFailureCount());
    }

    @Test
    void asyncSaturationDropsOldestAndCounts(@TempDir File dir)
            throws Exception {
        File file = new File(dir, "saturated.log");
        CountDownLatch gate = new CountDownLatch(1);
        FileLogSystem sink = FileLogSystem.forTest(file,
                new LogFileOptions().asyncQueueCapacity(4), gate);
        // Writer thread is gated, so the queue fills deterministically:
        // 10 offered, capacity 4, the oldest 6 must be dropped.
        for (int i = 0; i < 10; i++) {
            sink.log("cap", "line-" + i, i);
        }
        assertEquals(4, sink.getQueuedCount());
        assertEquals(6, sink.getDroppedCount());
        gate.countDown();
        sink.close();
        List<String> lines = read(file);
        assertEquals(4, lines.size());
        assertTrue(lines.get(0).contains("line-6"), lines.get(0));
        assertTrue(lines.get(3).contains("line-9"), lines.get(3));
    }

    @Test
    void diskFullCountsFailuresAndNeverThrows() throws Exception {
        File devFull = new File("/dev/full");
        org.junit.jupiter.api.Assumptions.assumeTrue(devFull.exists());
        FileLogSystem sink = new FileLogSystem(devFull);
        sink.log("cap", "into the void", 0); // ENOSPC on flush
        sink.log("cap", "still no throw", 0);
        assertTrue(sink.getFailureCount() >= 1,
                "write failures counted: " + sink.getFailureCount());
        sink.close(); // must not throw
        sink.log("cap", "after close", 0);
        assertTrue(sink.getFailureCount() >= 2);
    }

    @Test
    void unboundedByDefaultPreservesHistoricalBehavior(@TempDir File dir)
            throws Exception {
        File file = new File(dir, "plain.log");
        FileLogSystem sink = new FileLogSystem(file);
        for (int i = 0; i < 100; i++) {
            sink.log("cap", pad("line-" + i, 200), i);
        }
        sink.close();
        assertEquals(100, read(file).size());
        assertFalse(new File(dir, "plain.log.1").exists(), "no rotation");
        assertEquals(0, sink.getDroppedCount());
        assertEquals(0, sink.getQueuedCount());
    }
}
