package com.rmsftc.utils.power.caching;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BulkReadCacheTest {

    private final FakeClock clock = new FakeClock();
    private final BulkReadCache reads = new BulkReadCache(clock);

    @Test
    void manualModeSnapshotOnlyChangesOnRefresh() {
        AtomicInteger encoder = new AtomicInteger(100);
        BulkReadCache.CachedValue<Integer> fl =
                reads.register("control", "fl", encoder::get);
        assertNull(fl.get());
        reads.refresh();
        assertEquals(100, fl.get());
        encoder.set(250);
        assertEquals(100, fl.get()); // snapshot, no bus traffic
        reads.refresh();
        assertEquals(250, fl.get());
        assertEquals(2, reads.getRefreshCount());
    }

    @Test
    void hubHookRunsBeforeSuppliers() {
        List<String> order = new ArrayList<>();
        reads.registerHub("control", () -> order.add("clear"));
        reads.register("control", "fl", () -> {
            order.add("read");
            return 1;
        });
        reads.refresh();
        assertEquals(Arrays.asList("clear", "read"), order);
    }

    @Test
    void autoModeRefreshesWhenStale() {
        AtomicInteger encoder = new AtomicInteger(1);
        reads.setMode(BulkCacheMode.AUTO);
        reads.setMaxAgeMillis(20);
        BulkReadCache.CachedValue<Integer> fl =
                reads.register("fl", encoder::get);
        assertEquals(1, fl.get()); // first read refreshes
        encoder.set(2);
        clock.advanceMillis(10);
        assertEquals(1, fl.get()); // still fresh
        clock.advanceMillis(15);
        assertEquals(2, fl.get()); // stale: refreshed
    }

    @Test
    void throwingSupplierKeepsPreviousValue() {
        AtomicInteger calls = new AtomicInteger();
        BulkReadCache.CachedValue<Integer> fl = reads.register("fl", () -> {
            if (calls.incrementAndGet() == 2) {
                throw new RuntimeException("i2c glitch");
            }
            return calls.get() * 10;
        });
        BulkReadCache.CachedValue<Integer> fr =
                reads.register("fr", () -> 7);
        assertEquals(2, reads.refresh());
        assertEquals(1, reads.refresh()); // fl failed, fr fine
        assertEquals(10, fl.get());
        assertEquals(7, fr.get());
        assertEquals(1, fl.getFailureCount());
        assertEquals(3, reads.refresh() + 1); // fl recovers next refresh
        assertEquals(30, fl.get());
    }

    @Test
    void ageAndSummary() {
        reads.register("fl", () -> 1);
        assertTrue(Double.isInfinite(reads.ageMillis()));
        reads.refresh();
        clock.advanceMillis(8);
        assertEquals(8.0, reads.ageMillis(), 0.001);
        assertTrue(reads.summary().contains("MANUAL"));
    }
}
