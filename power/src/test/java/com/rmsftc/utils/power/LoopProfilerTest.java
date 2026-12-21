package com.rmsftc.utils.power;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoopProfilerTest {

    @Test
    void measureTimesSectionsWithFakeClock() {
        FakeClock clock = new FakeClock();
        LoopProfiler profiler = new LoopProfiler(clock);
        profiler.measure("vision", () -> clock.advanceMillis(6));
        profiler.measure("drive", () -> clock.advanceMillis(2));
        profiler.measure("vision", () -> clock.advanceMillis(4));

        SectionStats vision = profiler.getSection("vision");
        assertEquals(2, vision.getCount());
        assertEquals(5.0, vision.getMeanMillis(), 1e-9);
        assertEquals(6.0, vision.getMaxMillis(), 1e-9);
        assertEquals(4.0, vision.getMinMillis(), 1e-9);
        assertEquals(4.0, vision.getLastMillis(), 1e-9);
        assertEquals("vision", profiler.worstSection().getName());
        List<SectionStats> snap = profiler.snapshot();
        assertEquals("vision", snap.get(0).getName());
        assertEquals("drive", snap.get(1).getName());
    }

    @Test
    void scopeAndSupplierForms() {
        FakeClock clock = new FakeClock();
        LoopProfiler profiler = new LoopProfiler(clock);
        try (LoopProfiler.Scope ignored = profiler.scope("outer")) {
            clock.advanceMillis(3);
            String value = profiler.measure("inner", () -> {
                clock.advanceMillis(1);
                return "done";
            });
            assertEquals("done", value);
        }
        assertEquals(4.0,
                profiler.getSection("outer").getMeanMillis(), 1e-9);
        assertEquals(1.0,
                profiler.getSection("inner").getMeanMillis(), 1e-9);
    }

    @Test
    void beginEndAndUnmatchedEnd() {
        FakeClock clock = new FakeClock();
        LoopProfiler profiler = new LoopProfiler(clock);
        profiler.begin("io");
        clock.advanceMillis(2.5);
        profiler.end("io");
        assertEquals(2.5,
                profiler.getSection("io").getMeanMillis(), 1e-9);
        profiler.end("never-begun"); // logged, not thrown
        assertEquals(0, profiler.getSection("never-begun").getCount());
    }

    @Test
    void loopPeriodHzAndOverruns() {
        FakeClock clock = new FakeClock();
        LoopProfiler profiler = new LoopProfiler(clock);
        profiler.setLoopBudgetMillis(20);
        profiler.loopStart();
        clock.advanceMillis(10);
        profiler.loopEnd();
        assertEquals(10.0, profiler.getLastLoopBodyMillis(), 1e-9);
        clock.advanceMillis(4);
        profiler.loopStart();       // period 14ms
        clock.advanceMillis(30);
        profiler.loopStart();       // period 30ms -> overrun
        assertEquals(2, profiler.getLoopCount());
        assertEquals(1, profiler.getOverrunCount());
        assertEquals(22.0, profiler.getLoopStats().getMeanMillis(), 1e-9);
        assertEquals(1000.0 / 22.0, profiler.getLoopHz(), 1e-9);
        assertTrue(profiler.summary().contains("overruns 1"));
    }

    @Test
    void percentilesOverWindow() {
        LoopProfiler profiler = new LoopProfiler(new FakeClock(), 256);
        for (int i = 1; i <= 100; i++) {
            profiler.recordMillis("s", i);
        }
        SectionStats s = profiler.getSection("s");
        assertEquals(100, s.getCount());
        assertEquals(50.5, s.getMeanMillis(), 1e-9);
        assertEquals(50.5, s.getP50Millis(), 1e-9);
        assertEquals(95.05, s.getP95Millis(), 1e-6);
        assertEquals(99.01, s.getP99Millis(), 1e-6);
        assertEquals(100, s.getMaxMillis(), 1e-9);
    }

    @Test
    void windowSlidesButCountAndMaxPersist() {
        LoopProfiler profiler = new LoopProfiler(new FakeClock(), 8);
        profiler.recordMillis("s", 100);
        for (int i = 0; i < 20; i++) {
            profiler.recordMillis("s", 1);
        }
        SectionStats s = profiler.getSection("s");
        assertEquals(21, s.getCount());
        assertEquals(100, s.getMaxMillis(), 1e-9);
        assertEquals(1.0, s.getP95Millis(), 1e-9); // 100 slid out
    }

    @Test
    void exceptionsPropagateAndStillRecord() {
        FakeClock clock = new FakeClock();
        LoopProfiler profiler = new LoopProfiler(clock);
        AtomicInteger calls = new AtomicInteger();
        assertThrows(RuntimeException.class, () ->
                profiler.measure("boom", () -> {
                    calls.incrementAndGet();
                    clock.advanceMillis(1);
                    throw new RuntimeException("x");
                }));
        assertEquals(1, calls.get());
        assertEquals(1, profiler.getSection("boom").getCount());
    }

    @Test
    void resetAndEmptySummary() {
        LoopProfiler profiler = new LoopProfiler(new FakeClock());
        assertNull(profiler.worstSection());
        assertTrue(profiler.summary().contains("no samples"));
        profiler.recordMillis("s", 5);
        profiler.recordLoopMillis(10);
        profiler.reset();
        assertEquals(0, profiler.getLoopCount());
        assertTrue(profiler.snapshot().isEmpty());
    }
}
