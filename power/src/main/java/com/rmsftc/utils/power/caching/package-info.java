/**
 * Photon-style hardware caching: write coalescing with cache
 * tolerance, refresh-rate caps, and per-kind parallel-across-hubs
 * flushing ({@link com.rmsftc.utils.power.caching.WriteCoalescer}),
 * plus manual bulk-read snapshots
 * ({@link com.rmsftc.utils.power.caching.BulkReadCache}). Pure JVM;
 * the Lynx hub wiring lives in the {@code ftc} module
 * ({@code LynxBulkCache}).
 */
package com.rmsftc.utils.power.caching;
