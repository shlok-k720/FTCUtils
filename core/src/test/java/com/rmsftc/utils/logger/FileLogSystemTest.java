package com.rmsftc.utils.logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileLogSystemTest {

    enum ModuleType implements LogType {
        CMD1, TREES;
        @Override public String label() { return name(); }
    }

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    @Test
    void appendsTimestampedTypedLines(@TempDir File dir) throws Exception {
        File file = new File(dir, "nested/ftcutils.log");
        FileLogSystem sink = new FileLogSystem(file);
        Logger.attachLogger(sink);
        Logger.info("cap", "utility line");
        Logger.warn(ModuleType.CMD1, "cap", "typed warning");
        Logger.debug(ModuleType.TREES, "cap", "filtered out by default");
        sink.close();

        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).matches(
                "\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}"
                        + " \\[INFO\\] \\[UTILITY\\] cap: utility line"), lines.get(0));
        assertTrue(lines.get(1).contains("[WARN] [CMD1] cap: typed warning"),
                lines.get(1));
        assertEquals(0, sink.getFailureCount());
        assertFalse(sink.isOpen());
    }

    @Test
    void appendsAcrossInstancesAndCloseIsIdempotent(@TempDir File dir) throws Exception {
        File file = new File(dir, "log.txt");
        FileLogSystem first = new FileLogSystem(file.getPath());
        first.log("cap", "one", 0);
        first.close();
        first.close(); // must not throw or count as a failure
        assertEquals(0, first.getFailureCount());

        FileLogSystem second = new FileLogSystem(file);
        second.log(ModuleType.TREES, LogLevel.ERROR, "cap", "two", 0);
        second.close();

        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).endsWith("cap: one"));
        assertTrue(lines.get(1).contains("[ERROR] [TREES] cap: two"));
    }

    @Test
    void writesAfterCloseAreDroppedAndCounted(@TempDir File dir) throws Exception {
        FileLogSystem sink = new FileLogSystem(new File(dir, "log.txt"));
        sink.close();
        sink.log("cap", "too late", 0); // must not throw
        assertEquals(1, sink.getFailureCount());
    }
}
