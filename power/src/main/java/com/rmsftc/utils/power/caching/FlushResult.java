package com.rmsftc.utils.power.caching;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** What one {@link WriteCoalescer} flush did. Immutable. */
public final class FlushResult {
    private final List<String> written;
    private final List<String> skippedTolerance;
    private final List<String> deferredRefreshCap;
    private final List<String> failed;
    private final int coalesced;
    private final double durationMillis;
    private final double estimatedSavedMillis;

    FlushResult(List<String> written, List<String> skippedTolerance,
                List<String> deferredRefreshCap, List<String> failed,
                int coalesced, double durationMillis,
                double estimatedSavedMillis) {
        this.written = immutable(written);
        this.skippedTolerance = immutable(skippedTolerance);
        this.deferredRefreshCap = immutable(deferredRefreshCap);
        this.failed = immutable(failed);
        this.coalesced = coalesced;
        this.durationMillis = durationMillis;
        this.estimatedSavedMillis = estimatedSavedMillis;
    }

    private static List<String> immutable(List<String> in) {
        return Collections.unmodifiableList(new ArrayList<>(in));
    }

    /** Channels actually written this flush, in write order. */
    public List<String> getWritten() { return written; }
    /** Queued values dropped as within tolerance of the last write. */
    public List<String> getSkippedTolerance() { return skippedTolerance; }
    /** Values still queued, held back by their refresh cap. */
    public List<String> getDeferredRefreshCap() { return deferredRefreshCap; }
    /** Writers that threw; their values stay queued for retry. */
    public List<String> getFailed() { return failed; }
    /** Queued values overwritten by a newer value before flushing. */
    public int getCoalesced() { return coalesced; }
    public double getDurationMillis() { return durationMillis; }
    /**
     * Writes avoided (coalesced + tolerance-skipped) times the
     * coalescer's estimated cost per write. An estimate for tuning,
     * not a measurement.
     */
    public double getEstimatedSavedMillis() { return estimatedSavedMillis; }

    public String summary() {
        return String.format(Locale.ROOT,
                "Flush wrote %d skipped %d deferred %d failed %d "
                        + "coalesced %d in %.2f ms (est. saved %.2f ms)",
                written.size(), skippedTolerance.size(),
                deferredRefreshCap.size(), failed.size(), coalesced,
                durationMillis, estimatedSavedMillis);
    }

    @Override public String toString() { return summary(); }
}
