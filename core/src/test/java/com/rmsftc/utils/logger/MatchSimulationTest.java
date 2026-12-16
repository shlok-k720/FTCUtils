package com.rmsftc.utils.logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Scenario/model tests: whole-match logging flows and the telemetry
 * clutter problem the type filter exists for, exercised end to end
 * rather than method by method.
 */
class MatchSimulationTest {

    enum ModuleType implements LogType {
        CMD1, CMD2, TREES, DATAFLOW, GOAP;
        @Override public String label() { return name(); }
    }

    private final long[] now = {1_765_844_224_000L};

    @AfterEach
    void tearDown() {
        CrashCapture.uninstall();
        Logger.reset();
    }

    /** A driver-station telemetry fake: latest line per caption. */
    private static final class FakeTelemetry implements LogSystem {
        final Map<String, String> latestByCaption = new LinkedHashMap<>();
        final List<String> all = new ArrayList<>();

        @Override
        public void log(String caption, String data, double ts) {
            log(LogType.UTILITY, LogLevel.INFO, caption, data, ts);
        }

        @Override
        public void log(LogType type, LogLevel level, String caption,
                        String data, double ts) {
            String line = "[" + level
                    + (type == LogType.UTILITY ? "" : " " + type.label())
                    + "] " + data;
            latestByCaption.put(caption, line);
            all.add(caption + ": " + line);
        }
    }

    @Test
    void fullMatchInitAutoTeleopStop(@TempDir File dir) throws Exception {
        Logger.setTimeSourceForTesting(() -> now[0]);
        Logger.setDedupeEnabled(true);
        Logger.setRingBufferAutoDump(true);

        // ---- init: session file + CSV + telemetry, like LogSinks ----
        LogSession session = LogSession.builder("RedAuto")
                .startedAtMs(now[0])
                .batteryVoltage(13.1)
                .version("ftcSdk", "12.0.0")
                .version("app", "2.3.0")
                .detail("alliance", "RED")
                .build();
        LogFileOptions fileOptions = new LogFileOptions()
                .asyncQueueCapacity(2048).maxFiles(20)
                .maxTotalBytes(50_000_000);
        FileLogSystem fileLog = FileLogSystem.forSession(dir, session, fileOptions);
        CsvValueLogSystem values = CsvValueLogSystem.forSession(dir, session,
                new LogFileOptions().asyncQueueCapacity(16384).maxFiles(20));
        FakeTelemetry telemetry = new FakeTelemetry();
        Logger.attachLogger(fileLog);
        Logger.attachLogger(telemetry);
        Logger.attachValueSink(values);

        Logger.info("OpMode", "init: hardware mapped, battery 13.1V");
        Logger.faults().raise("camera-not-seen", "AprilTag camera warming up");

        // ---- auto (30 s at ~50 Hz): modules log verbosely, robot acts ----
        for (int tick = 0; tick < 1500; tick++) {
            now[0] += 20;
            for (ModuleType type : ModuleType.values()) {
                Logger.debug(type, "Scheduler", "tick " + tick + " " + type);
                Logger.info(type, "Scheduler", "state " + tick);
            }
            Logger.logValue("shooterRpm", 3000 + tick % 50);
            Logger.logValueEvery("battery", 1000, "batteryVoltage",
                    13.1 - tick * 0.0002);
            if (tick % 300 == 0) {
                Logger.info("Auto", "scoring cycle " + (tick / 300));
            }
        }
        Logger.faults().clear("camera-not-seen");
        Logger.info("Auto", "parked");

        // ---- teleop (2 min): driver warnings, a jam, throttled spam ----
        for (int tick = 0; tick < 6000; tick++) {
            now[0] += 20;
            Logger.debug(ModuleType.CMD1, "Scheduler", "teleop tick " + tick);
            Logger.warnEvery("overspeed", 5000, "Shooter",
                    "rpm above target: " + (3200 + tick % 7));
            Logger.logValue("shooterRpm", 3100 + tick % 30);
            if (tick >= 2000 && tick < 2100) {
                // Jam warning re-logged every loop for 2 seconds.
                Logger.warn("Shooter", "jam detected");
                if (tick == 2000) {
                    Logger.faults().raise("shooter-jam", "ball stuck");
                }
            }
            if (tick == 2100) {
                Logger.faults().clear("shooter-jam");
                Logger.info("Shooter", "jam cleared by driver");
            }
        }

        // ---- stop ----
        Logger.info("OpMode", "stop: " + Logger.faults().summary());
        Logger.flush();
        Logger.removeLogger(fileLog);
        fileLog.close();
        values.close();

        // Telemetry stayed clean: no module DEBUG/INFO ever reached it,
        // captions are only the robot's own plus Fault.
        for (String line : telemetry.all) {
            assertFalse(line.contains("Scheduler"),
                    "module clutter on telemetry: " + line);
            assertFalse(line.contains("[DEBUG"), line);
        }
        assertTrue(telemetry.latestByCaption.containsKey("Auto"));
        assertTrue(telemetry.latestByCaption.get("OpMode")
                .contains("Faults: none active (2 raised total)"),
                telemetry.latestByCaption.get("OpMode"));

        // The jam collapsed: first line, the fault-raise line breaking
        // the run, one more jam line, then a repeat summary — not 100.
        long jamLines = telemetry.all.stream()
                .filter(line -> line.contains("jam detected")).count();
        assertEquals(3, jamLines);
        assertTrue(telemetry.all.stream().anyMatch(
                line -> line.contains("(repeated 98 more times)")));
        // Throttled overspeed: 120 s / 5 s = 24, not 6000.
        long overspeed = telemetry.all.stream()
                .filter(line -> line.contains("rpm above target")).count();
        assertEquals(24, overspeed);

        // File: header, the match story, no module clutter either
        // (same filtering), nothing dropped by the async writer.
        String log = new String(Files.readAllBytes(fileLog.getFile().toPath()),
                StandardCharsets.UTF_8);
        assertTrue(log.startsWith("# FTCUtils log session"));
        assertTrue(log.contains("# batteryVoltage: 13.10 V"));
        assertTrue(log.contains("# version.app: 2.3.0"));
        assertTrue(log.contains("init: hardware mapped"));
        assertTrue(log.contains("scoring cycle 4"));
        assertTrue(log.contains("parked"));
        assertTrue(log.contains("raised 'shooter-jam'"));
        assertTrue(log.contains("cleared 'shooter-jam'"));
        assertFalse(log.contains("tick 1499"),
                "filtered module debug not in file (ring buffer has it)");
        assertEquals(0, fileLog.getDroppedCount());
        assertEquals(0, fileLog.getFailureCount());
        assertTrue(fileLog.getFile().getName().endsWith("_RedAuto.log"));

        // Ring buffer kept the filtered run-up anyway.
        assertEquals(Logger.DEFAULT_RING_BUFFER_CAPACITY,
                Logger.ringBufferLines().size());

        // CSV: every shooter sample, throttled battery, parseable.
        List<String> csv = Files.readAllLines(values.getFile().toPath(),
                StandardCharsets.UTF_8);
        assertEquals(CsvValueLogSystem.HEADER, csv.get(0));
        long rpmRows = csv.stream().filter(l -> l.contains(",shooterRpm,")).count();
        long batteryRows = csv.stream()
                .filter(l -> l.contains(",batteryVoltage,")).count();
        assertEquals(1500 + 6000, rpmRows);
        assertEquals(30, batteryRows, "1 Hz over 30 s of auto");
        assertEquals(0, values.getDroppedCount());
    }

    @Test
    void telemetryClutterScenarioQuietDefaults() {
        FakeTelemetry telemetry = new FakeTelemetry();
        Logger.attachLogger(telemetry);

        // Five verbose subsystems, a full match of chatter each.
        for (int tick = 0; tick < 1000; tick++) {
            for (ModuleType type : ModuleType.values()) {
                Logger.debug(type, "Module", type + " tick " + tick);
                Logger.info(type, "Module", type + " state " + tick);
            }
        }
        Logger.info("Robot", "ready");
        Logger.warn(ModuleType.GOAP, "Planner", "no plan found");
        Logger.error(ModuleType.TREES, "Tree", "node failed");

        // Only the robot's own line and the two problems got through.
        assertEquals(3, telemetry.all.size());
        assertTrue(telemetry.all.get(0).contains("ready"));
        assertTrue(telemetry.all.get(1).contains("[WARN GOAP]"));
        assertTrue(telemetry.all.get(2).contains("[ERROR TREES]"));

        // Debugging one subsystem opts exactly that one in.
        Logger.enableType(ModuleType.CMD1);
        Logger.debug(ModuleType.CMD1, "Module", "now visible");
        Logger.debug(ModuleType.CMD2, "Module", "still hidden");
        assertEquals(4, telemetry.all.size());
        assertTrue(telemetry.all.get(3).contains("now visible"));

        // A per-type floor silences even its warnings when it gets loud.
        Logger.setMinimumLevel(ModuleType.GOAP, LogLevel.ERROR);
        Logger.warn(ModuleType.GOAP, "Planner", "no plan again");
        Logger.error(ModuleType.GOAP, "Planner", "planner crashed");
        assertEquals(5, telemetry.all.size());
        assertTrue(telemetry.all.get(4).contains("planner crashed"));
    }

    @Test
    void errorMidMatchDumpsDebugRunUpToFileOnly(@TempDir File dir)
            throws Exception {
        FileLogSystem fileLog = FileLogSystem.forSession(dir,
                new LogSession("TeleOp"), null);
        FakeTelemetry telemetry = new FakeTelemetry();
        Logger.attachLogger(fileLog);
        Logger.attachLogger(telemetry);
        Logger.setRingBufferAutoDump(true);

        for (int tick = 0; tick < 100; tick++) {
            Logger.debug(ModuleType.DATAFLOW, "Graph", "node " + tick + " ok");
        }
        Logger.error("Intake", "motor stalled");
        Logger.flush();
        fileLog.close();

        String log = new String(Files.readAllBytes(fileLog.getFile().toPath()),
                StandardCharsets.UTF_8);
        assertTrue(log.contains("motor stalled"));
        assertTrue(log.contains("RingBuffer:"));
        assertTrue(log.contains("node 99 ok"),
                "debug run-up dumped to file after the error");
        // Telemetry saw the error and the dump under one caption
        // (latest wins), never 100 separate clutter lines.
        assertEquals(101, telemetry.all.size());
        assertTrue(telemetry.latestByCaption.get("RingBuffer")
                .contains("node 99 ok"));
        assertEquals(2, telemetry.latestByCaption.size(),
                "only Intake + RingBuffer captions on the driver station");
    }
}
