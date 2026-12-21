package com.rmsftc.utils.power.caching;

import java.util.Locale;

/** Immutable snapshot of one {@link WriteCoalescer} channel. */
public final class WriteChannelStats {
    private final String name;
    private final WriteKind kind;
    private final String hub;
    private final double lastWritten;
    private final double pendingValue;
    private final boolean hasPending;
    private final long queued;
    private final long written;
    private final long coalesced;
    private final long skippedTolerance;
    private final long deferredRefreshCap;
    private final long failures;

    WriteChannelStats(String name, WriteKind kind, String hub,
                      double lastWritten, double pendingValue,
                      boolean hasPending, long queued, long written,
                      long coalesced, long skippedTolerance,
                      long deferredRefreshCap, long failures) {
        this.name = name;
        this.kind = kind;
        this.hub = hub;
        this.lastWritten = lastWritten;
        this.pendingValue = pendingValue;
        this.hasPending = hasPending;
        this.queued = queued;
        this.written = written;
        this.coalesced = coalesced;
        this.skippedTolerance = skippedTolerance;
        this.deferredRefreshCap = deferredRefreshCap;
        this.failures = failures;
    }

    public String getName() { return name; }
    public WriteKind getKind() { return kind; }
    public String getHub() { return hub; }
    /** Last value actually written; NaN if never written. */
    public double getLastWritten() { return lastWritten; }
    public double getPendingValue() { return pendingValue; }
    public boolean hasPending() { return hasPending; }
    public long getQueued() { return queued; }
    public long getWritten() { return written; }
    public long getCoalesced() { return coalesced; }
    public long getSkippedTolerance() { return skippedTolerance; }
    public long getDeferredRefreshCap() { return deferredRefreshCap; }
    public long getFailures() { return failures; }

    /** Fraction of queued values that never reached the bus, 0..1. */
    public double getSuppressionRatio() {
        return queued == 0 ? 0.0
                : (double) (coalesced + skippedTolerance) / queued;
    }

    public String summary() {
        return String.format(Locale.ROOT,
                "%s (%s@%s) queued %d written %d coalesced %d "
                        + "skipped %d deferred %d failures %d",
                name, kind, hub, queued, written, coalesced,
                skippedTolerance, deferredRefreshCap, failures);
    }

    @Override public String toString() { return summary(); }
}
