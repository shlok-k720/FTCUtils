package com.rmsftc.utils.power.caching;

/**
 * How a {@link BulkReadCache} refreshes, mirroring the Lynx
 * {@code BulkCachingMode} the FTC adapter sets on each hub.
 */
public enum BulkCacheMode {
    /**
     * Snapshot only changes on {@link BulkReadCache#refresh()} —
     * call it once at the top of the loop and every read that loop
     * is consistent and free. This is the fast mode, and the one
     * Photon-style code assumes.
     */
    MANUAL,
    /**
     * A read older than the cache's max age refreshes first.
     * Convenient, but a refresh can land mid-loop and make two
     * reads in one loop disagree.
     */
    AUTO
}
