package com.rmsftc.utils.power;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The result of one {@link CurrentBudget#allocate()}: how many amps
 * each consumer was granted versus what it asked for. Immutable
 * snapshot — safe to keep and read from another thread (the
 * dashboard does).
 *
 * <p>The number robot code usually wants is {@link #scaleFor}:
 * multiply the power you were about to write by it.
 * {@link #applyToPower} does that with clamping.
 */
public final class Allocation {

    /** One consumer's line in the allocation. */
    public static final class Entry {
        private final String name;
        private final CurrentPriority priority;
        private final double requestedAmps;
        private final double grantedAmps;

        Entry(String name, CurrentPriority priority,
              double requestedAmps, double grantedAmps) {
            this.name = name;
            this.priority = priority;
            this.requestedAmps = requestedAmps;
            this.grantedAmps = grantedAmps;
        }

        public String getName() { return name; }
        public CurrentPriority getPriority() { return priority; }
        public double getRequestedAmps() { return requestedAmps; }
        public double getGrantedAmps() { return grantedAmps; }
        /** Granted/requested in [0, 1]; 1 when nothing was requested. */
        public double getScale() {
            return requestedAmps <= 0 ? 1.0
                    : Math.min(1.0, grantedAmps / requestedAmps);
        }
        /** True when granted less than requested (cut by the budget). */
        public boolean isShed() {
            return grantedAmps < requestedAmps - 1e-9;
        }

        @Override public String toString() {
            return String.format(Locale.ROOT, "%s %.2f/%.2fA (x%.2f)",
                    name, grantedAmps, requestedAmps, getScale());
        }
    }

    private final List<Entry> entries;
    private final Map<String, Entry> byName;
    private final double budgetAmps;
    private final double effectiveBudgetAmps;
    private final double derateFactor;
    private final double totalRequestedAmps;
    private final double totalGrantedAmps;
    private final long timestampNanos;

    Allocation(List<Entry> entries, double budgetAmps,
               double effectiveBudgetAmps, double derateFactor,
               long timestampNanos) {
        this.entries = Collections.unmodifiableList(
                new ArrayList<>(entries));
        this.byName = new LinkedHashMap<>();
        double requested = 0;
        double granted = 0;
        for (Entry e : entries) {
            byName.put(e.getName(), e);
            requested += e.getRequestedAmps();
            granted += e.getGrantedAmps();
        }
        this.budgetAmps = budgetAmps;
        this.effectiveBudgetAmps = effectiveBudgetAmps;
        this.derateFactor = derateFactor;
        this.totalRequestedAmps = requested;
        this.totalGrantedAmps = granted;
        this.timestampNanos = timestampNanos;
    }

    static Allocation empty(double budgetAmps, double effective,
                            double derate, long timestampNanos) {
        return new Allocation(Collections.<Entry>emptyList(),
                budgetAmps, effective, derate, timestampNanos);
    }

    /** Every consumer's line, in registration order. */
    public List<Entry> getEntries() { return entries; }
    /** One consumer's line, or {@code null} if not registered then. */
    public Entry getEntry(String name) { return byName.get(name); }
    /** Configured budget before reserve/derate. */
    public double getBudgetAmps() { return budgetAmps; }
    /** Budget actually shared out: (budget − reserve) × derate. */
    public double getEffectiveBudgetAmps() { return effectiveBudgetAmps; }
    public double getDerateFactor() { return derateFactor; }
    public double getTotalRequestedAmps() { return totalRequestedAmps; }
    public double getTotalGrantedAmps() { return totalGrantedAmps; }
    public long getTimestampNanos() { return timestampNanos; }
    /** True when total demand exceeded the effective budget. */
    public boolean isOverBudget() {
        return totalRequestedAmps > effectiveBudgetAmps + 1e-9;
    }
    /** Amps of headroom left (negative when over budget). */
    public double getHeadroomAmps() {
        return effectiveBudgetAmps - totalRequestedAmps;
    }

    /** Amps granted to {@code name} (0 if unknown). */
    public double grantedFor(String name) {
        Entry e = byName.get(name);
        return e == null ? 0 : e.getGrantedAmps();
    }

    /**
     * Power scale for {@code name} in [0, 1]: 1 = full power,
     * 0.5 = write half the power you planned. Unknown names get 1
     * (unregistered mechanisms are not the budget's business).
     */
    public double scaleFor(String name) {
        Entry e = byName.get(name);
        return e == null ? 1.0 : e.getScale();
    }

    /** {@code power * scaleFor(name)}, clamped to [-1, 1]. */
    public double applyToPower(String name, double power) {
        double scaled = power * scaleFor(name);
        if (!Double.isFinite(scaled)) {
            return 0;
        }
        return Math.max(-1.0, Math.min(1.0, scaled));
    }

    /** Names of consumers cut below their request, worst scale first. */
    public List<String> shedConsumers() {
        List<Entry> shed = new ArrayList<>();
        for (Entry e : entries) {
            if (e.isShed()) {
                shed.add(e);
            }
        }
        Collections.sort(shed, (a, b) ->
                Double.compare(a.getScale(), b.getScale()));
        List<String> names = new ArrayList<>();
        for (Entry e : shed) {
            names.add(e.getName());
        }
        return names;
    }

    /** One telemetry line. */
    public String summary() {
        return String.format(Locale.ROOT,
                "Current %.1f/%.1fA granted of %.1fA requested%s%s",
                totalGrantedAmps, effectiveBudgetAmps, totalRequestedAmps,
                derateFactor < 1.0
                        ? String.format(Locale.ROOT, " (derate %.2f)", derateFactor)
                        : "",
                isOverBudget() ? " OVER BUDGET shed=" + shedConsumers() : "");
    }

    @Override public String toString() { return summary(); }
}
