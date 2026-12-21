package com.rmsftc.utils.ftc.hardware;

import com.qualcomm.hardware.lynx.LynxModule;
import com.qualcomm.robotcore.hardware.HardwareMap;
import com.rmsftc.utils.power.caching.BulkReadCache;
import com.rmsftc.utils.power.PowerSystem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Wires the Lynx hubs' manual bulk cache into a
 * {@link BulkReadCache}: every hub is set to
 * {@code BulkCachingMode.MANUAL} and its {@code clearBulkCache()}
 * becomes the hub hook, so {@code bulkReads.refresh()} at the top
 * of the loop costs one bulk packet per hub and every encoder /
 * sensor read after it is served from that packet.
 *
 * <pre>
 * LynxBulkCache bulk = LynxBulkCache.install(hardwareMap, power);
 * BulkReadCache.CachedValue&lt;Integer&gt; fl =
 *         power.bulkReads().register("fl", flMotor::getCurrentPosition);
 * // top of loop:
 * power.bulkReads().refresh();
 * // ... fl.get() is free ...
 * // at stop, if you want the SDK default back:
 * bulk.restoreAuto();
 * </pre>
 *
 * <p>This is the public-API half of the PhotonCore recipe. The
 * other half — not waiting for Lynx write acknowledgements —
 * reaches into SDK internals and needs USB hub-to-hub cabling
 * instead of RS485; FTCUtils does not do that (see
 * {@code WriteCoalescer} for the write-side savings that are safe
 * in pure JVM code).
 *
 * <p>Hub names are {@code hub0}, {@code hub1}, ... in
 * {@code hardwareMap.getAll(LynxModule.class)} order unless you
 * pass your own names. Register reads under any hub name — the
 * name only groups them for display; the clear hook is what
 * matters, and every hook runs on every refresh.
 */
public final class LynxBulkCache {

    /** One hub's bulk-cache controls; faked in tests. */
    public interface HubHandle {
        void setManual();
        void clearBulkCache();
        void setAuto();
    }

    private final List<HubHandle> hubs;
    private final List<String> hubNames;

    public LynxBulkCache(List<HubHandle> hubs, List<String> hubNames,
                         BulkReadCache bulkReads) {
        Objects.requireNonNull(hubs, "hubs");
        Objects.requireNonNull(hubNames, "hubNames");
        Objects.requireNonNull(bulkReads, "bulkReads");
        if (hubs.size() != hubNames.size()) {
            throw new IllegalArgumentException(
                    "hubs and hubNames must have the same size");
        }
        this.hubs = new ArrayList<>(hubs);
        this.hubNames = new ArrayList<>(hubNames);
        for (int i = 0; i < hubs.size(); i++) {
            HubHandle hub = hubs.get(i);
            hub.setManual();
            bulkReads.registerHub(hubNames.get(i), hub::clearBulkCache);
        }
    }

    /** Installs on every Lynx hub in the hardware map. */
    public static LynxBulkCache install(HardwareMap hardwareMap,
                                        BulkReadCache bulkReads) {
        Objects.requireNonNull(hardwareMap, "hardwareMap");
        List<HubHandle> handles = new ArrayList<>();
        List<String> names = new ArrayList<>();
        int index = 0;
        for (LynxModule module : hardwareMap.getAll(LynxModule.class)) {
            handles.add(new LynxHubHandle(module));
            names.add("hub" + index++);
        }
        return new LynxBulkCache(handles, names, bulkReads);
    }

    /** Installs into a {@link PowerSystem}'s bulk reads. */
    public static LynxBulkCache install(HardwareMap hardwareMap,
                                        PowerSystem power) {
        Objects.requireNonNull(power, "power");
        return install(hardwareMap, power.bulkReads());
    }

    public List<String> getHubNames() {
        return Collections.unmodifiableList(hubNames);
    }

    public int size() { return hubs.size(); }

    /** Clears every hub's bulk cache now (one bulk packet each). */
    public void clearAll() {
        for (HubHandle hub : hubs) {
            hub.clearBulkCache();
        }
    }

    /** Returns every hub to {@code BulkCachingMode.AUTO}. */
    public void restoreAuto() {
        for (HubHandle hub : hubs) {
            hub.setAuto();
        }
    }

    private static final class LynxHubHandle implements HubHandle {
        private final LynxModule module;

        LynxHubHandle(LynxModule module) { this.module = module; }

        @Override public void setManual() {
            module.setBulkCachingMode(LynxModule.BulkCachingMode.MANUAL);
        }

        @Override public void clearBulkCache() {
            module.clearBulkCache();
        }

        @Override public void setAuto() {
            module.setBulkCachingMode(LynxModule.BulkCachingMode.AUTO);
        }
    }
}
