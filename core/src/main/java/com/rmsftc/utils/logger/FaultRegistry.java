package com.rmsftc.utils.logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Named faults with counts and an active/cleared lifecycle — the
 * "what is wrong with the robot right now" registry, as opposed to
 * the log's "what happened" history:
 *
 * <pre>
 * Logger.faults().raise("shooter-jam", "ball stuck at ramp");
 * // ... later, once cleared:
 * Logger.faults().clear("shooter-jam");
 * telemetry.addData("Faults", Logger.faults().summary());
 * // Faults: 1 active: camera-lost x2 (4 raised total)
 * </pre>
 *
 * <p>Raising an already-active fault just increments its count (no
 * log spam from a loop re-raising every iteration); the transitions
 * are what log — WARN when a fault becomes active, INFO when it
 * clears — through {@link Logger} under the {@code "Fault"} caption.
 * {@link #summary()} is one telemetry-ready line naming every active
 * fault with its raise count, so the driver station shows current
 * problems at a glance instead of scrolling history.
 *
 * <p>{@link Logger#faults()} is the shared registry; construct your
 * own for an isolated one (tests, a subsystem that wants its own
 * summary line). A standalone registry logs transitions too unless
 * constructed with {@code logTransitions} false.
 */
public final class FaultRegistry {
    private final boolean logTransitions;
    private final Map<String, MutableFault> faults = new LinkedHashMap<>();
    private long totalRaises;

    /** A registry that logs fault transitions through {@link Logger}. */
    public FaultRegistry() {
        this(true);
    }

    public FaultRegistry(boolean logTransitions) {
        this.logTransitions = logTransitions;
    }

    private static final class MutableFault {
        final String name;
        long count;
        boolean active;
        long firstRaisedMs;
        long lastRaisedMs;
        long lastClearedMs;
        String detail;

        MutableFault(String name) {
            this.name = name;
        }
    }

    /** An immutable snapshot of one fault. */
    public static final class Fault {
        private final String name;
        private final long count;
        private final boolean active;
        private final long firstRaisedMs;
        private final long lastRaisedMs;
        private final long lastClearedMs;
        private final String detail;

        Fault(MutableFault fault) {
            this.name = fault.name;
            this.count = fault.count;
            this.active = fault.active;
            this.firstRaisedMs = fault.firstRaisedMs;
            this.lastRaisedMs = fault.lastRaisedMs;
            this.lastClearedMs = fault.lastClearedMs;
            this.detail = fault.detail;
        }

        public String getName() {
            return name;
        }

        /** How many times this fault has been raised, ever. */
        public long getCount() {
            return count;
        }

        public boolean isActive() {
            return active;
        }

        public long getFirstRaisedMs() {
            return firstRaisedMs;
        }

        public long getLastRaisedMs() {
            return lastRaisedMs;
        }

        /** When it last cleared, or 0 if it never has. */
        public long getLastClearedMs() {
            return lastClearedMs;
        }

        /** The detail from the most recent raise, or null. */
        public String getDetail() {
            return detail;
        }

        @Override
        public String toString() {
            return name + " x" + count + (active ? " (active)" : " (cleared)");
        }
    }

    /** Raises {@code name} with no detail. See {@link #raise(String, String)}. */
    public Fault raise(String name) {
        return raise(name, null);
    }

    /**
     * Raises the named fault: creates it on first use, marks it
     * active, increments its count. Logs WARN only on the
     * inactive-to-active transition. Returns the fault snapshot.
     */
    public Fault raise(String name, String detail) {
        Objects.requireNonNull(name, "name");
        Fault snapshot;
        boolean transition;
        synchronized (this) {
            MutableFault fault = faults.get(name);
            if (fault == null) {
                fault = new MutableFault(name);
                fault.firstRaisedMs = System.currentTimeMillis();
                faults.put(name, fault);
            }
            transition = !fault.active;
            fault.active = true;
            fault.count++;
            fault.lastRaisedMs = System.currentTimeMillis();
            if (detail != null) {
                fault.detail = detail;
            }
            totalRaises++;
            snapshot = new Fault(fault);
        }
        if (transition && logTransitions) {
            Logger.warn("Fault", "raised '" + name + "'"
                    + (detail == null ? "" : ": " + detail)
                    + " (x" + snapshot.getCount() + ")");
        }
        return snapshot;
    }

    /**
     * Clears the named fault (logs INFO on the transition). Returns
     * true when it was active; clearing an unknown or already-cleared
     * fault is a no-op returning false.
     */
    public boolean clear(String name) {
        Objects.requireNonNull(name, "name");
        long count;
        synchronized (this) {
            MutableFault fault = faults.get(name);
            if (fault == null || !fault.active) {
                return false;
            }
            fault.active = false;
            fault.lastClearedMs = System.currentTimeMillis();
            count = fault.count;
        }
        if (logTransitions) {
            Logger.info("Fault", "cleared '" + name + "' (x" + count + ")");
        }
        return true;
    }

    /** Clears every active fault. Returns how many were active. */
    public int clearAll() {
        List<String> active = new ArrayList<>();
        synchronized (this) {
            for (MutableFault fault : faults.values()) {
                if (fault.active) {
                    active.add(fault.name);
                }
            }
        }
        for (String name : active) {
            clear(name);
        }
        return active.size();
    }

    public synchronized boolean isActive(String name) {
        MutableFault fault = faults.get(Objects.requireNonNull(name, "name"));
        return fault != null && fault.active;
    }

    /** Raise count for {@code name}, 0 when never raised. */
    public synchronized long count(String name) {
        MutableFault fault = faults.get(Objects.requireNonNull(name, "name"));
        return fault == null ? 0 : fault.count;
    }

    /** Snapshot of {@code name}, or null when never raised. */
    public synchronized Fault getFault(String name) {
        MutableFault fault = faults.get(Objects.requireNonNull(name, "name"));
        return fault == null ? null : new Fault(fault);
    }

    /** Every fault ever raised, in first-raise order. */
    public synchronized List<Fault> faults() {
        List<Fault> snapshots = new ArrayList<>();
        for (MutableFault fault : faults.values()) {
            snapshots.add(new Fault(fault));
        }
        return snapshots;
    }

    /** Currently active faults, in first-raise order. */
    public synchronized List<Fault> activeFaults() {
        List<Fault> snapshots = new ArrayList<>();
        for (MutableFault fault : faults.values()) {
            if (fault.active) {
                snapshots.add(new Fault(fault));
            }
        }
        return snapshots;
    }

    public synchronized int activeCount() {
        int active = 0;
        for (MutableFault fault : faults.values()) {
            if (fault.active) {
                active++;
            }
        }
        return active;
    }

    /** Total raises across all faults, ever. */
    public synchronized long totalRaises() {
        return totalRaises;
    }

    public synchronized boolean hasActiveFaults() {
        return activeCount() > 0;
    }

    /**
     * One telemetry-ready line:
     * {@code "Faults: none active (3 raised total)"} or
     * {@code "Faults: 2 active: shooter-jam x3, camera-lost x1 (4 raised total)"}.
     */
    public synchronized String summary() {
        List<Fault> active = activeFaults();
        StringBuilder out = new StringBuilder("Faults: ");
        if (active.isEmpty()) {
            out.append("none active");
        } else {
            out.append(active.size()).append(" active: ");
            for (int i = 0; i < active.size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                out.append(active.get(i).getName())
                        .append(" x").append(active.get(i).getCount());
            }
        }
        out.append(" (").append(totalRaises).append(" raised total)");
        return out.toString();
    }

    /** Forgets every fault and count. Does not log. */
    public synchronized void reset() {
        faults.clear();
        totalRaises = 0;
    }
}
