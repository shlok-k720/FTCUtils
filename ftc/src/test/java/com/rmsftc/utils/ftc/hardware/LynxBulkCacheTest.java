package com.rmsftc.utils.ftc.hardware;

import com.rmsftc.utils.power.caching.BulkReadCache;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LynxBulkCacheTest {

    private static final class FakeHub implements LynxBulkCache.HubHandle {
        final List<String> calls = new ArrayList<>();
        @Override public void setManual() { calls.add("manual"); }
        @Override public void clearBulkCache() { calls.add("clear"); }
        @Override public void setAuto() { calls.add("auto"); }
    }

    @Test
    void installSetsManualAndRefreshClearsEachHub() {
        FakeHub control = new FakeHub();
        FakeHub expansion = new FakeHub();
        BulkReadCache reads = new BulkReadCache();
        LynxBulkCache bulk = new LynxBulkCache(
                Arrays.asList(control, expansion),
                Arrays.asList("hub0", "hub1"), reads);
        assertEquals(Arrays.asList("manual"), control.calls);
        AtomicInteger encoder = new AtomicInteger(5);
        BulkReadCache.CachedValue<Integer> fl =
                reads.register("hub0", "fl", encoder::get);
        reads.refresh();
        assertEquals(Arrays.asList("manual", "clear"), control.calls);
        assertEquals(Arrays.asList("manual", "clear"), expansion.calls);
        assertEquals(5, fl.get());
        bulk.restoreAuto();
        assertEquals(Arrays.asList("manual", "clear", "auto"), control.calls);
        assertEquals(Arrays.asList("hub0", "hub1"), bulk.getHubNames());
    }
}
