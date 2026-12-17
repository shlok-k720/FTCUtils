package com.rmsftc.utils.logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoggerTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    @Test
    void logReachesAttachedSystems() {
        List<String> events = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> events.add(caption + ": " + data));
        Logger.log("test", "hello");
        assertEquals(Arrays.asList("test: hello"), events);
    }

    @Test
    void logWithNoSystemsIsNoOp() {
        // Must not throw.
        Logger.log("test", "nobody listening");
    }

    @Test
    void removeAndReset() {
        List<String> events = new ArrayList<>();
        LogSystem system = (caption, data, ts) -> events.add(data);
        Logger.attachLogger(system);
        Logger.log("c", "one");
        Logger.removeLogger(system);
        Logger.log("c", "two");
        assertEquals(Arrays.asList("one"), events);

        Logger.attachLogger(system);
        Logger.reset();
        Logger.log("c", "three");
        assertEquals(Arrays.asList("one"), events);
    }

    @Test
    void timestampIsPositive() {
        double[] ts = {0};
        Logger.attachLogger((caption, data, t) -> ts[0] = t);
        Logger.log("c", "d");
        assertTrue(ts[0] > 0);
    }

    @Test
    void minimumLevelDropsLowerEventsAndResetRestoresIt() {
        List<String> events = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> events.add(data));
        Logger.setMinimumLevel(LogLevel.WARN);
        Logger.debug("c", "debug");
        Logger.info("c", "info");
        Logger.warn("c", "warn");
        Logger.error("c", "error");
        assertEquals(Arrays.asList("warn", "error"), events);
        assertFalse(Logger.isEnabled(LogLevel.INFO));
        assertTrue(Logger.isEnabled(LogLevel.WARN));

        Logger.reset();
        assertEquals(LogLevel.DEBUG, Logger.getMinimumLevel());
        assertFalse(Logger.isEnabled(LogLevel.ERROR)); // no sinks attached
    }

    @Test
    void levelReachesLevelAwareSinks() {
        List<String> events = new ArrayList<>();
        Logger.attachSink((level, caption, data) ->
                events.add(level + " " + caption + ": " + data));
        Logger.debug("cap", "d");
        Logger.warn("cap", "w");
        Logger.log("cap", "plain log is INFO");
        assertEquals(Arrays.asList(
                "DEBUG cap: d", "WARN cap: w", "INFO cap: plain log is INFO"), events);
    }

    @Test
    void lazyMessageOnlyBuiltWhenDelivered() {
        boolean[] built = {false};
        Logger.debug("c", () -> { built[0] = true; return "x"; });
        assertFalse(built[0]); // nobody listening

        List<String> events = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> events.add(data));
        Logger.setMinimumLevel(LogLevel.WARN);
        Logger.debug("c", () -> { built[0] = true; return "x"; });
        assertFalse(built[0]); // below the minimum

        Logger.warn("c", () -> { built[0] = true; return "built"; });
        assertTrue(built[0]);
        assertEquals(Arrays.asList("built"), events);
    }

    @Test
    void brokenSinkDoesNotBreakCallerOrOtherSinks() {
        List<String> events = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> {
            throw new RuntimeException("sink is down");
        });
        Logger.attachLogger((caption, data, ts) -> events.add(data));
        Logger.error("c", "still delivered"); // must not throw
        assertEquals(Arrays.asList("still delivered"), events);
        assertEquals(1, Logger.getSinkFailureCount());
    }

    @Test
    void throwingLazySupplierIsCountedNotThrown() {
        Logger.attachLogger((caption, data, ts) -> {});
        Logger.info("c", () -> { throw new RuntimeException("bad builder"); });
        assertEquals(1, Logger.getSinkFailureCount());
    }

    @Test
    void warnAndErrorAppendTheException() {
        List<String> events = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> events.add(data));
        Logger.error("c", "failed", new IllegalStateException("boom"));
        assertEquals(Arrays.asList("failed [IllegalStateException: boom]"), events);
    }

    @Test
    void nullArgumentsThrowEvenWithNoSinks() {
        assertThrows(NullPointerException.class, () -> Logger.log(null, "d"));
        assertThrows(NullPointerException.class,
                () -> Logger.log(LogLevel.INFO, "c", (String) null));
        assertThrows(NullPointerException.class,
                () -> Logger.setMinimumLevel(null));
    }

    enum ModuleType implements LogType {
        CMD1, TREES;
        @Override public String label() { return name(); }
    }

    @Test
    void onlyUtilityAndWarnErrorDeliveredByDefault() {
        List<String> events = new ArrayList<>();
        Logger.attachSink((type, level, caption, data) ->
                events.add(type.label() + "/" + level + " " + data));
        Logger.debug("c", "utility debug");
        Logger.info(ModuleType.CMD1, "c", "cmd1 info");
        Logger.debug(ModuleType.TREES, "c", "trees debug");
        Logger.warn(ModuleType.CMD1, "c", "cmd1 warn");
        Logger.error(ModuleType.TREES, "c", "trees error");
        assertEquals(Arrays.asList(
                "UTILITY/DEBUG utility debug",
                "CMD1/WARN cmd1 warn",
                "TREES/ERROR trees error"), events);
        assertTrue(Logger.isTypeEnabled(LogType.UTILITY));
        assertFalse(Logger.isTypeEnabled(ModuleType.CMD1));
        assertFalse(Logger.isEnabled(ModuleType.CMD1, LogLevel.INFO));
        assertTrue(Logger.isEnabled(ModuleType.CMD1, LogLevel.WARN));
    }

    @Test
    void enableDisableAndAllowlistTypes() {
        List<String> events = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> events.add(data));
        Logger.enableType(ModuleType.CMD1);
        Logger.info(ModuleType.CMD1, "c", "cmd1 on");
        Logger.info(ModuleType.TREES, "c", "trees still off");
        Logger.disableType(ModuleType.CMD1);
        Logger.info(ModuleType.CMD1, "c", "cmd1 off again");
        Logger.setEnabledTypes(ModuleType.TREES);
        Logger.info(ModuleType.TREES, "c", "trees on");
        Logger.info("c", "utility now off");
        Logger.warn("c", "utility warn still on");
        Logger.enableAllTypes();
        Logger.info(ModuleType.CMD1, "c", "everything on");
        Logger.disableType(ModuleType.CMD1);
        Logger.info(ModuleType.CMD1, "c", "except cmd1");
        assertEquals(Arrays.asList(
                "cmd1 on", "trees on", "utility warn still on",
                "everything on"), events);

        Logger.reset();
        assertTrue(Logger.isTypeEnabled(LogType.UTILITY));
        assertFalse(Logger.isTypeEnabled(ModuleType.TREES));
        assertEquals(1, Logger.getEnabledTypes().size());
    }

    @Test
    void setDisabledTypesEnablesEverythingElse() {
        List<String> events = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> events.add(data));
        Logger.setDisabledTypes(ModuleType.TREES);
        Logger.info(ModuleType.CMD1, "c", "cmd1 on");
        Logger.info(ModuleType.TREES, "c", "trees off");
        Logger.info("c", "utility on");
        Logger.warn(ModuleType.TREES, "c", "trees warn still on");
        assertFalse(Logger.isTypeEnabled(ModuleType.TREES));
        assertTrue(Logger.isTypeEnabled(ModuleType.CMD1));
        assertTrue(Logger.isTypeEnabled(LogType.UTILITY));

        // Replaces, not adds: TREES comes back, CMD1 goes off.
        Logger.setDisabledTypes(ModuleType.CMD1);
        Logger.info(ModuleType.TREES, "c", "trees back on");
        Logger.info(ModuleType.CMD1, "c", "cmd1 now off");

        // enableType opts one back in; empty denylist enables all.
        Logger.enableType(ModuleType.CMD1);
        Logger.info(ModuleType.CMD1, "c", "cmd1 back on");
        Logger.setDisabledTypes(ModuleType.CMD1, ModuleType.TREES);
        Logger.setDisabledTypes();
        Logger.info(ModuleType.TREES, "c", "everything on");
        assertEquals(Arrays.asList(
                "cmd1 on", "utility on", "trees warn still on",
                "trees back on", "cmd1 back on", "everything on"), events);

        Logger.reset();
        assertTrue(Logger.isTypeEnabled(LogType.UTILITY));
        assertFalse(Logger.isTypeEnabled(ModuleType.CMD1));
    }

    @Test
    void typedLazyMessageOnlyBuiltWhenTypeEnabled() {
        boolean[] built = {false};
        Logger.attachLogger((caption, data, ts) -> {});
        Logger.debug(ModuleType.CMD1, "c",
                () -> { built[0] = true; return "x"; });
        assertFalse(built[0]);
        Logger.enableType(ModuleType.CMD1);
        Logger.debug(ModuleType.CMD1, "c",
                () -> { built[0] = true; return "x"; });
        assertTrue(built[0]);
    }
}
