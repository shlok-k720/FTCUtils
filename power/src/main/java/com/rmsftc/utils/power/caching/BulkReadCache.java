package com.rmsftc.utils.power.caching;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.logger.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Manual bulk-read caching, pure JVM: register every sensor read
 * once, {@link #refresh()} once per loop, and read the snapshot
 * for free the rest of the loop.
 *
 * <p>On the robot this pairs with the Lynx bulk cache: the
 * {@code ftc} module's {@code LynxBulkCache} sets each hub to
 * {@code BulkCachingMode.MANUAL} and registers its
 * {@code clearBulkCache()} as a hub hook here, so one refresh =
 * one bulk packet per hub instead of one bus transaction per
 * encoder/sensor read. Photon-style code assumes exactly this
 * discipline; this class makes it explicit and testable.
 *
 * <pre>
 * BulkReadCache reads = new BulkReadCache();
 * reads.registerHub("control", hub::clearBulkCache);
 * CachedValue&lt;Integer&gt; flTicks = reads.register("control", "fl",
 *         flMotor::getCurrentPosition);
 * // top of loop:
 * reads.refresh();
 * int ticks = flTicks.get();        // snapshot, no bus traffic
 * double ageMs = flTicks.ageMillis();
 * </pre>
 *
 * <p>{@link BulkCacheMode#MANUAL} (default) never refreshes behind
 * your back. {@link BulkCacheMode#AUTO} refreshes a stale snapshot
 * on read. A throwing supplier is caught and counted; its previous
 * value is kept (or {@code null} before the first success), and
 * the other reads still refresh. Hub hooks run before that hub's
 * suppliers, in registration order.
 */
public final class BulkReadCache {

    /** A typed handle to one cached read. */
    public static final class CachedValue<T> {
        private final BulkReadCache owner;
        private final String hub;
        private final String name;
        private final Supplier<T> supplier;
        private T value;
        private boolean hasValue;
        private long refreshedAtNanos = Long.MIN_VALUE;
        private long refreshCount;
        private long failureCount;
        private long readCount;

        private CachedValue(BulkReadCache owner, String hub, String name,
                            Supplier<T> supplier) {
            this.owner = owner;
            this.hub = hub;
            this.name = name;
            this.supplier = supplier;
        }

        /**
         * The snapshot value. In AUTO mode a stale snapshot
         * refreshes first; in MANUAL mode this never touches
         * hardware. Null before the first successful refresh.
         */
        public T get() {
            synchronized (owner) {
                readCount++;
                if (owner.mode == BulkCacheMode.AUTO
                        && (!hasValue || ageMillisLocked()
                                > owner.maxAgeMillis)) {
                    owner.refreshLocked();
                }
                return value;
            }
        }

        /** Snapshot value, or {@code fallback} when there is none yet. */
        public T getOr(T fallback) {
            T current = get();
            return current != null ? current : fallback;
        }

        public boolean hasValue() {
            synchronized (owner) { return hasValue; }
        }

        /** Snapshot age in ms; infinite before the first refresh. */
        public double ageMillis() {
            synchronized (owner) { return ageMillisLocked(); }
        }

        private double ageMillisLocked() {
            return refreshedAtNanos == Long.MIN_VALUE
                    ? Double.POSITIVE_INFINITY
                    : (owner.nowNanos() - refreshedAtNanos) / 1e6;
        }

        public String getHub() { return hub; }
        public String getName() { return name; }
        public long getRefreshCount() {
            synchronized (owner) { return refreshCount; }
        }
        public long getFailureCount() {
            synchronized (owner) { return failureCount; }
        }
        public long getReadCount() {
            synchronized (owner) { return readCount; }
        }

        @Override public String toString() {
            return name + "=" + value;
        }
    }

    private final Clock clock;
    private final Map<String, Runnable> hubHooks = new LinkedHashMap<>();
    private final Map<String, CachedValue<?>> values = new LinkedHashMap<>();
    private BulkCacheMode mode = BulkCacheMode.MANUAL;
    private double maxAgeMillis = 20.0;
    private long refreshCount;
    private long lastRefreshNanos = Long.MIN_VALUE;
    private double lastRefreshDurationMillis;

    public BulkReadCache() { this(null); }

    /** {@code clock == null} uses the shared core clock. */
    public BulkReadCache(Clock clock) { this.clock = clock; }

    /**
     * Registers a hub's pre-refresh hook (on the robot:
     * {@code hub::clearBulkCache}). Hooks run in registration
     * order, before any supplier.
     */
    public synchronized BulkReadCache registerHub(String hub,
                                                  Runnable clearAction) {
        requireName(hub, "hub");
        Objects.requireNonNull(clearAction, "clearAction");
        if (hubHooks.containsKey(hub)) {
            throw new IllegalArgumentException("hub already registered: " + hub);
        }
        hubHooks.put(hub, clearAction);
        return this;
    }

    /** Short alias for {@link #registerHub}. */
    public BulkReadCache hub(String hub, Runnable clearAction) {
        return registerHub(hub, clearAction);
    }

    /** Registers one cached read on a hub (hook optional). */
    public synchronized <T> CachedValue<T> register(String hub, String name,
                                                    Supplier<T> supplier) {
        requireName(hub, "hub");
        requireName(name, "name");
        Objects.requireNonNull(supplier, "supplier");
        if (values.containsKey(name)) {
            throw new IllegalArgumentException(
                    "read already registered: " + name);
        }
        CachedValue<T> cached = new CachedValue<>(this, hub, name, supplier);
        values.put(name, cached);
        return cached;
    }

    /** Registers one cached read on the default hub. */
    public <T> CachedValue<T> register(String name, Supplier<T> supplier) {
        return register(WriteChannel.DEFAULT_HUB, name, supplier);
    }

    @SuppressWarnings("unchecked")
    public synchronized <T> CachedValue<T> get(String name) {
        return (CachedValue<T>) values.get(name);
    }

    public synchronized int size() { return values.size(); }

    public synchronized void setMode(BulkCacheMode mode) {
        this.mode = Objects.requireNonNull(mode, "mode");
    }

    public synchronized BulkCacheMode getMode() { return mode; }

    /** AUTO-mode staleness limit. Default 20 ms (one loop). */
    public synchronized void setMaxAgeMillis(double millis) {
        if (!Double.isFinite(millis) || millis < 0) {
            throw new IllegalArgumentException("maxAgeMillis must be >= 0");
        }
        this.maxAgeMillis = millis;
    }

    public synchronized double getMaxAgeMillis() { return maxAgeMillis; }

    /**
     * Runs every hub hook, then every supplier, replacing the
     * snapshot. Returns how many reads succeeded.
     */
    public synchronized int refresh() {
        return refreshLocked();
    }

    private int refreshLocked() {
        long start = nowNanos();
        for (Map.Entry<String, Runnable> hook : hubHooks.entrySet()) {
            try {
                hook.getValue().run();
            } catch (Throwable t) {
                Logger.error("BulkReadCache",
                        "hub hook '" + hook.getKey() + "' threw", t);
            }
        }
        int ok = 0;
        for (CachedValue<?> cached : values.values()) {
            if (refreshOne(cached)) {
                ok++;
            }
        }
        refreshCount++;
        lastRefreshNanos = nowNanos();
        lastRefreshDurationMillis = (lastRefreshNanos - start) / 1e6;
        return ok;
    }

    private <T> boolean refreshOne(CachedValue<T> cached) {
        try {
            cached.value = cached.supplier.get();
            cached.hasValue = true;
            cached.refreshedAtNanos = nowNanos();
            cached.refreshCount++;
            return true;
        } catch (Throwable t) {
            cached.failureCount++;
            Logger.error("BulkReadCache",
                    "read '" + cached.name + "' threw", t);
            return false;
        }
    }

    public synchronized long getRefreshCount() { return refreshCount; }

    public synchronized double getLastRefreshDurationMillis() {
        return lastRefreshDurationMillis;
    }

    /** Age of the newest snapshot in ms; infinite if never refreshed. */
    public synchronized double ageMillis() {
        return lastRefreshNanos == Long.MIN_VALUE
                ? Double.POSITIVE_INFINITY
                : (nowNanos() - lastRefreshNanos) / 1e6;
    }

    public synchronized List<CachedValue<?>> snapshot() {
        return new ArrayList<>(values.values());
    }

    public synchronized String summary() {
        return String.format(Locale.ROOT,
                "BulkReads %d read(s) %d hub(s) mode %s refreshes %d "
                        + "last %.2f ms age %.1f ms",
                values.size(), hubHooks.size(), mode, refreshCount,
                lastRefreshDurationMillis, ageMillis());
    }

    /** Clears snapshot values and statistics; registrations stay. */
    public synchronized void reset() {
        refreshCount = 0;
        lastRefreshNanos = Long.MIN_VALUE;
        lastRefreshDurationMillis = 0;
        for (CachedValue<?> cached : values.values()) {
            cached.value = null;
            cached.hasValue = false;
            cached.refreshedAtNanos = Long.MIN_VALUE;
            cached.refreshCount = 0;
            cached.failureCount = 0;
            cached.readCount = 0;
        }
    }

    private long nowNanos() {
        Clock c = clock != null ? clock : Clock.getInstance();
        return c.nowNanos();
    }

    private static void requireName(String value, String what) {
        Objects.requireNonNull(value, what);
        if (value.trim().isEmpty()) {
            throw new IllegalArgumentException(what + " must not be blank");
        }
    }
}
