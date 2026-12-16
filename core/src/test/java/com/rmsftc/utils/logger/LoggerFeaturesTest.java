package com.rmsftc.utils.logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoggerFeaturesTest {

    enum ModuleType implements LogType {
        CMD1, TREES;
        @Override public String label() { return name(); }
    }

    private final long[] now = {1_000_000L};

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    private List<String> attach() {
        List<String> events = new ArrayList<>();
        Logger.attachSink((type, level, caption, data) ->
                events.add(type.label() + "/" + level + " " + caption + ": " + data));
        return events;
    }

    // ------------------------- per-type minimum ------------------------

    @Test
    void perTypeMinimumCutsThatTypeOnlyIncludingWarn() {
        List<String> events = attach();
        Logger.enableType(ModuleType.CMD1);
        Logger.setMinimumLevel(ModuleType.CMD1, LogLevel.ERROR);
        Logger.debug(ModuleType.CMD1, "c", "cmd1 debug");
        Logger.info(ModuleType.CMD1, "c", "cmd1 info");
        Logger.warn(ModuleType.CMD1, "c", "cmd1 warn cut by per-type floor");
        Logger.error(ModuleType.CMD1, "c", "cmd1 error");
        Logger.warn(ModuleType.TREES, "c", "trees warn still passes");
        Logger.info("c", "utility info");
        assertEquals(Arrays.asList(
                "CMD1/ERROR c: cmd1 error",
                "TREES/WARN c: trees warn still passes",
                "UTILITY/INFO c: utility info"), events);
        assertEquals(LogLevel.ERROR, Logger.getTypeMinimumLevel(ModuleType.CMD1));
        assertNull(Logger.getTypeMinimumLevel(ModuleType.TREES));
        assertFalse(Logger.isEnabled(ModuleType.CMD1, LogLevel.WARN));
        assertTrue(Logger.isEnabled(ModuleType.CMD1, LogLevel.ERROR));

        Logger.clearMinimumLevel(ModuleType.CMD1);
        assertNull(Logger.getTypeMinimumLevel(ModuleType.CMD1));
        Logger.warn(ModuleType.CMD1, "c", "cmd1 warn back");
        assertEquals(4, events.size());

        Logger.setMinimumLevel(ModuleType.CMD1, LogLevel.ERROR);
        Logger.reset();
        assertNull(Logger.getTypeMinimumLevel(ModuleType.CMD1));
    }

    @Test
    void perTypeMinimumStacksWithGlobalMinimum() {
        List<String> events = attach();
        Logger.setMinimumLevel(LogLevel.WARN);
        Logger.setMinimumLevel(ModuleType.CMD1, LogLevel.INFO);
        // Effective floor for CMD1 is WARN (the higher of the two).
        Logger.info(ModuleType.CMD1, "c", "below global");
        Logger.warn(ModuleType.CMD1, "c", "at global");
        assertEquals(Arrays.asList("CMD1/WARN c: at global"), events);
    }

    // ------------------------------ dedupe -----------------------------

    @Test
    void dedupeCollapsesConsecutiveRepeatsWithSummary() {
        List<String> events = attach();
        Logger.setDedupeEnabled(true);
        for (int i = 0; i < 5; i++) {
            Logger.warn("Shooter", "jam detected");
        }
        Logger.info("Shooter", "cleared");
        Logger.warn("Shooter", "jam detected"); // non-consecutive: delivered
        Logger.flush();
        assertEquals(Arrays.asList(
                "UTILITY/WARN Shooter: jam detected",
                "UTILITY/WARN Shooter: jam detected (repeated 4 more times)",
                "UTILITY/INFO Shooter: cleared",
                "UTILITY/WARN Shooter: jam detected"), events);
        assertEquals(4, Logger.getDedupedCount());
    }

    @Test
    void dedupeOffByDefaultAndFlushEmitsPendingSummary() {
        List<String> events = attach();
        Logger.warn("c", "same");
        Logger.warn("c", "same");
        assertEquals(2, events.size()); // historical behavior preserved

        Logger.setDedupeEnabled(true);
        Logger.warn("c", "same");
        Logger.warn("c", "same");
        Logger.warn("c", "same");
        assertEquals(3, events.size());
        Logger.flushDedupe();
        assertEquals("UTILITY/WARN c: same (repeated 2 more times)",
                events.get(3));
        Logger.setDedupeEnabled(false);
        assertFalse(Logger.isDedupeEnabled());
    }

    @Test
    void dedupeDistinguishesTypeLevelAndCaption() {
        List<String> events = attach();
        Logger.setDedupeEnabled(true);
        Logger.warn("c", "same data");
        Logger.error("c", "same data");       // different level
        Logger.warn("other", "same data");    // different caption
        Logger.warn(ModuleType.CMD1, "c", "same data"); // different type
        Logger.flush();
        assertEquals(4, events.size());
        assertEquals(0, Logger.getDedupedCount());
    }

    // ----------------------------- throttle ----------------------------

    @Test
    void throttleCapsPerCallSiteKey() {
        Logger.setTimeSourceForTesting(() -> now[0]);
        List<String> events = attach();
        assertTrue(Logger.logEvery("overspeed", 1000, "Shooter", "too fast"));
        now[0] += 100;
        assertFalse(Logger.logEvery("overspeed", 1000, "Shooter", "too fast"));
        assertTrue(Logger.logEvery("other-key", 1000, "Shooter", "too fast"));
        now[0] += 900; // exactly one interval after the first
        assertTrue(Logger.logEvery("overspeed", 1000, "Shooter", "too fast"));
        assertEquals(3, events.size());

        // Zero interval never throttles; negative is a programming error.
        assertTrue(Logger.logEvery("overspeed", 0, "Shooter", "too fast"));
        assertThrows(IllegalArgumentException.class,
                () -> Logger.logEvery("k", -1, "c", "d"));
    }

    @Test
    void throttleLazyMessageAndFilteredEventsDoNotConsumeSlot() {
        Logger.setTimeSourceForTesting(() -> now[0]);
        List<String> events = attach();
        boolean[] built = {false};
        // CMD1 debug is filtered by default: no build, no slot consumed.
        assertFalse(Logger.logEvery(ModuleType.CMD1, LogLevel.DEBUG,
                "tick", 1000, "c", () -> { built[0] = true; return "x"; }));
        assertFalse(built[0]);
        Logger.enableType(ModuleType.CMD1);
        assertTrue(Logger.logEvery(ModuleType.CMD1, LogLevel.DEBUG,
                "tick", 1000, "c", () -> { built[0] = true; return "x"; }));
        assertTrue(built[0]);
        assertFalse(Logger.logEvery(ModuleType.CMD1, LogLevel.DEBUG,
                "tick", 1000, "c", () -> "y"));
        assertEquals(Arrays.asList("CMD1/DEBUG c: x"), events);
    }

    @Test
    void levelThrottleHelpers() {
        Logger.setTimeSourceForTesting(() -> now[0]);
        List<String> events = attach();
        assertTrue(Logger.debugEvery("k1", 500, "c", "d"));
        assertFalse(Logger.debugEvery("k1", 500, "c", "d"));
        assertTrue(Logger.warnEvery("k2", 500, "c", "w"));
        assertTrue(Logger.errorEvery("k3", 500, "c", "e"));
        assertTrue(Logger.infoEvery("k4", 500, "c", "i"));
        Logger.resetThrottles();
        assertTrue(Logger.debugEvery("k1", 500, "c", "d again"));
        assertEquals(5, events.size());
    }

    // ---------------------------- throwables ---------------------------

    @Test
    void throwableFormsLogFullStackTrace() {
        List<String> events = attach();
        IllegalStateException error = new IllegalStateException("boom");
        Logger.log(ModuleType.CMD1, error);
        Logger.error("Shooter", error);
        Logger.warn(ModuleType.TREES, "Vision", error);
        assertEquals(3, events.size());
        assertTrue(events.get(0).startsWith(
                "CMD1/ERROR IllegalStateException: java.lang.IllegalStateException: boom"),
                events.get(0));
        assertTrue(events.get(0).contains("at com.rmsftc.utils.logger"),
                "stack frames present");
        assertTrue(events.get(1).startsWith("UTILITY/ERROR Shooter:"));
        assertTrue(events.get(2).startsWith("TREES/WARN Vision:"));
        // The short summary form is unchanged.
        Logger.error("c", "failed", error);
        assertEquals("UTILITY/ERROR c: failed [IllegalStateException: boom]",
                events.get(3));
    }

    // ----------------------------- logValue ----------------------------

    @Test
    void logValueReachesValueSinksOnlyAndRespectsTypeFilter() {
        List<String> text = attach();
        List<String> values = new ArrayList<>();
        Logger.attachValueSink((type, name, value, ts) ->
                values.add(type.label() + " " + name + "=" + value));
        Logger.logValue("shooterRpm", 3120.5);
        Logger.logValue(ModuleType.CMD1, "loopMs", 4.2); // type disabled
        Logger.enableType(ModuleType.CMD1);
        Logger.logValue(ModuleType.CMD1, "loopMs", 4.2);
        assertEquals(Arrays.asList(
                "UTILITY shooterRpm=3120.5", "CMD1 loopMs=4.2"), values);
        assertTrue(text.isEmpty(), "values never reach text sinks");
        assertTrue(Logger.isValueEnabled(LogType.UTILITY));
    }

    @Test
    void logValueEveryThrottlesIndependentlyOfTextKeys() {
        Logger.setTimeSourceForTesting(() -> now[0]);
        List<String> values = new ArrayList<>();
        Logger.attachValueSink((type, name, value, ts) -> values.add(name));
        attach();
        assertTrue(Logger.logEvery("rpm", 1000, "c", "text"));
        assertTrue(Logger.logValueEvery("rpm", 1000, "shooterRpm", 3000));
        assertFalse(Logger.logValueEvery("rpm", 1000, "shooterRpm", 3001));
        now[0] += 1000;
        assertTrue(Logger.logValueEvery("rpm", 1000, "shooterRpm", 3002));
        assertEquals(2, values.size());
    }

    @Test
    void brokenValueSinkIsIsolatedAndCounted() {
        Logger.attachValueSink((type, name, value, ts) -> {
            throw new RuntimeException("csv is down");
        });
        List<String> values = new ArrayList<>();
        Logger.attachValueSink((type, name, value, ts) -> values.add(name));
        Logger.logValue("rpm", 1); // must not throw
        assertEquals(Arrays.asList("rpm"), values);
        assertEquals(1, Logger.getSinkFailureCount());
    }
}
