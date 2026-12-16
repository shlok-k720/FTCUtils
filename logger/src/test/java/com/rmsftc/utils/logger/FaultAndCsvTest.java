package com.rmsftc.utils.logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaultAndCsvTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    // ------------------------- fault lifecycle -------------------------

    @Test
    void faultLifecycleRaiseRepeatClearReraise() {
        List<String> events = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> events.add(caption + ": " + data));
        FaultRegistry faults = Logger.faults();

        assertEquals("Faults: none active (0 raised total)", faults.summary());
        faults.raise("shooter-jam", "ball stuck at ramp");
        assertTrue(faults.isActive("shooter-jam"));
        assertEquals(1, faults.count("shooter-jam"));

        // A loop re-raising every iteration counts, but does not spam.
        for (int i = 0; i < 99; i++) {
            faults.raise("shooter-jam");
        }
        assertEquals(100, faults.count("shooter-jam"));
        assertEquals(1, events.size(), "only the transition logged");
        assertTrue(events.get(0).contains("raised 'shooter-jam'"));

        faults.raise("camera-lost");
        assertEquals("Faults: 2 active: shooter-jam x100, camera-lost x1 "
                + "(101 raised total)", faults.summary());
        assertEquals(2, faults.activeCount());
        assertTrue(faults.hasActiveFaults());

        assertTrue(faults.clear("shooter-jam"));
        assertFalse(faults.clear("shooter-jam"), "already cleared");
        assertFalse(faults.clear("never-raised"));
        assertFalse(faults.isActive("shooter-jam"));
        assertEquals("Faults: 1 active: camera-lost x1 (101 raised total)",
                faults.summary());

        // Re-raise after clear: active again, count keeps history.
        FaultRegistry.Fault fault = faults.raise("shooter-jam", "again");
        assertTrue(fault.isActive());
        assertEquals(101, fault.getCount());
        assertEquals("again", fault.getDetail());
        assertTrue(fault.getLastClearedMs() > 0);
        assertEquals(2, faults.activeFaults().size());
        assertEquals(2, faults.faults().size());
        assertNull(faults.getFault("nope"));

        assertEquals(2, faults.clearAll());
        assertEquals("Faults: none active (102 raised total)", faults.summary());

        faults.reset();
        assertEquals(0, faults.totalRaises());
        assertEquals("Faults: none active (0 raised total)", faults.summary());
    }

    @Test
    void standaloneRegistryCanBeSilent() {
        List<String> events = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> events.add(data));
        FaultRegistry quiet = new FaultRegistry(false);
        quiet.raise("x");
        quiet.clear("x");
        assertTrue(events.isEmpty());
        assertEquals(1, quiet.count("x"));
    }

    // ------------------------------- CSV -------------------------------

    @Test
    void csvGraphingDataRoundTrips(@TempDir File dir) throws Exception {
        File file = new File(dir, "values.csv");
        CsvValueLogSystem csv = new CsvValueLogSystem(file,
                new LogFileOptions().asyncQueueCapacity(4096));
        Logger.attachValueSink(csv);
        // A shooter spin-up curve, sampled like a match loop would.
        long start = 1_765_844_224_000L;
        Logger.setTimeSourceForTesting(() -> start + 2000);
        for (int i = 0; i <= 50; i++) {
            double rpm = 3200 * (1 - Math.exp(-i / 10.0));
            csv.logValue(LogType.UTILITY, "shooterRpm", rpm, start + i * 20L);
            csv.logValue(LogType.UTILITY, "batteryVoltage",
                    13.0 - i * 0.004, start + i * 20L);
        }
        Logger.logValue("loopMs", 4.25);
        csv.close();

        List<String> lines = Files.readAllLines(file.toPath(),
                StandardCharsets.UTF_8);
        assertEquals(CsvValueLogSystem.HEADER, lines.get(0));
        assertEquals(1 + 102 + 1, lines.size());

        // Parse it back the way a graphing script would.
        List<Double> rpmSeries = new ArrayList<>();
        long lastTs = 0;
        for (int i = 1; i < lines.size(); i++) {
            String[] parts = lines.get(i).split(",");
            assertEquals(3, parts.length, lines.get(i));
            long ts = Long.parseLong(parts[0]);
            assertTrue(ts >= lastTs, "timestamps non-decreasing");
            lastTs = ts;
            double value = Double.parseDouble(parts[2]);
            if ("shooterRpm".equals(parts[1])) {
                rpmSeries.add(value);
            }
        }
        assertEquals(51, rpmSeries.size());
        assertEquals(0.0, rpmSeries.get(0), 1e-9);
        assertTrue(rpmSeries.get(50) > 3100 && rpmSeries.get(50) < 3200,
                "spin-up asymptotes: " + rpmSeries.get(50));
        for (int i = 1; i < rpmSeries.size(); i++) {
            assertTrue(rpmSeries.get(i) > rpmSeries.get(i - 1),
                    "monotonic spin-up");
        }
        assertEquals(0, csv.getDroppedCount());
        assertEquals(0, csv.getFailureCount());
    }

    @Test
    void csvHeaderOnceOnAppendAndNamesEscaped(@TempDir File dir)
            throws Exception {
        File file = new File(dir, "v.csv");
        CsvValueLogSystem first = new CsvValueLogSystem(file);
        first.logValue(LogType.UTILITY, "plain", 1.5, 1000);
        first.close();
        CsvValueLogSystem second = new CsvValueLogSystem(file);
        second.logValue(LogType.UTILITY, "weird,\"name\"", 2.5, 2000);
        second.close();

        List<String> lines = Files.readAllLines(file.toPath(),
                StandardCharsets.UTF_8);
        assertEquals(Arrays.asList(
                "timestamp_ms,name,value",
                "1000,plain,1.5",
                "2000,\"weird,\"\"name\"\"\",2.5"), lines);
        assertEquals("plain", CsvValueLogSystem.escape("plain"));
    }

    @Test
    void csvSessionNamingAndRotationKeepsHeader(@TempDir File dir)
            throws Exception {
        LogSession session = LogSession.builder("TeleOp")
                .startedAtMs(1_765_844_224_000L).build();
        CsvValueLogSystem csv = CsvValueLogSystem.forSession(dir, session,
                new LogFileOptions().maxFileBytes(300).maxFiles(2));
        assertTrue(csv.getFile().getName().endsWith("_TeleOp.csv"),
                csv.getFile().getName());
        for (int i = 0; i < 40; i++) {
            csv.logValue(LogType.UTILITY, "shooterRpm", 3000 + i, 1000 + i);
        }
        csv.close();
        List<String> lines = Files.readAllLines(csv.getFile().toPath(),
                StandardCharsets.UTF_8);
        assertEquals(CsvValueLogSystem.HEADER, lines.get(0),
                "fresh file after rotation gets its header");
        assertTrue(lines.get(lines.size() - 1).contains("3039"),
                "newest sample retained");
    }
}
