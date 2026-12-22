package com.rmsftc.utils.power;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.logger.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Shares a fixed current budget (amps) between mechanisms so the
 * robot sheds load gracefully instead of browning out: drive keeps
 * its current, the pre-spinning shooter gets cut.
 *
 * <pre>
 * CurrentBudget budget = new CurrentBudget(18.0);   // amps, tune to your robot
 * budget.register(CurrentConsumer.of("drive", CurrentPriority.CRITICAL, 12));
 * budget.register(CurrentConsumer.builder("shooter")
 *         .priority(CurrentPriority.HIGH).minAmps(1.5).build());
 * budget.register(CurrentConsumer.of("intake", CurrentPriority.NORMAL));
 *
 * // every loop, before writing powers:
 * Allocation a = budget
 *         .request("drive", CurrentBudget.estimateAmps(drivePower, 9.6))
 *         .request("shooter", shooterAmps)
 *         .request("intake", intakeAmps)
 *         .allocate();
 * drive.setPower(a.applyToPower("drive", drivePower));
 * </pre>
 *
 * <p>Allocation order: the effective budget is
 * {@code (budgetAmps − reserveAmps) × derateFactor} (the derate is
 * how {@link BrownoutDetector} tightens the budget as voltage
 * sags). Floors ({@code minAmps}) are granted first in priority
 * order; the rest is filled tier by tier
 * ({@link CurrentPriority#CRITICAL} first,
 * {@link CurrentPriority#SHEDDABLE} last), split within a tier in
 * proportion to remaining demand, respecting per-consumer caps.
 * Nobody is granted more than they requested or their cap.
 *
 * <p>Requests are sticky: {@link #request} sets a consumer's
 * current demand until changed, so a loop only updates what moved.
 * {@link #clearRequests()} zeroes all demand (e.g. at stop).
 *
 * <p>The default budget (18 A) is a conservative starting point,
 * not a hardware rating — set it from your hub/battery limits and
 * logged current. Thread-safe.
 */
public final class CurrentBudget {
    /** Conservative default total budget in amps; tune per robot. */
    public static final double DEFAULT_BUDGET_AMPS = 18.0;

    private final Clock clock;
    private final Map<String, CurrentConsumer> consumers =
            new LinkedHashMap<>();
    private final Map<String, Double> requests = new LinkedHashMap<>();
    private double budgetAmps;
    private double reserveAmps;
    private double derateFactor = 1.0;
    private Allocation lastAllocation;
    private long allocationCount;
    private long overBudgetCount;
    private double peakRequestedAmps;

    public CurrentBudget() {
        this(DEFAULT_BUDGET_AMPS, null);
    }

    public CurrentBudget(double budgetAmps) {
        this(budgetAmps, null);
    }

    /** {@code clock == null} uses the shared core clock. */
    public CurrentBudget(double budgetAmps, Clock clock) {
        setBudgetAmps(budgetAmps);
        this.clock = clock;
        this.lastAllocation = Allocation.empty(
                budgetAmps, effectiveBudgetAmps(), 1.0, nowNanos());
    }

    /**
     * Rough current estimate for a motor at {@code power} (-1..1):
     * {@code |power| × stallAmps}. Crude (real draw depends on load
     * and speed) but the right shape for budgeting: stall current
     * is the worst case a mechanism can ask for. Prefer measured
     * current ({@code motor.getCurrent(...)}) when you have it.
     */
    public static double estimateAmps(double power, double stallAmps) {
        if (!Double.isFinite(power) || !Double.isFinite(stallAmps)) {
            return 0;
        }
        return Math.min(1.0, Math.abs(power)) * Math.max(0, stallAmps);
    }

    public synchronized CurrentBudget register(CurrentConsumer consumer) {
        Objects.requireNonNull(consumer, "consumer");
        if (consumers.containsKey(consumer.getName())) {
            throw new IllegalArgumentException(
                    "consumer already registered: " + consumer.getName());
        }
        consumers.put(consumer.getName(), consumer);
        requests.put(consumer.getName(), 0.0);
        return this;
    }

    /** Registers a consumer without building one first. */
    public CurrentBudget register(String name, CurrentPriority priority) {
        return register(CurrentConsumer.of(name, priority));
    }

    /** Registers a consumer capped at {@code maxAmps}. */
    public CurrentBudget register(String name, CurrentPriority priority,
                                  double maxAmps) {
        return register(CurrentConsumer.of(name, priority, maxAmps));
    }

    /** Registers a consumer with a cap and a floor ({@code minAmps}). */
    public CurrentBudget register(String name, CurrentPriority priority,
                                  double maxAmps, double minAmps) {
        return register(CurrentConsumer.builder(name)
                .priority(priority).maxAmps(maxAmps).minAmps(minAmps)
                .build());
    }

    /** Registers a consumer with a floor and no cap. */
    public CurrentBudget registerWithFloor(String name,
                                           CurrentPriority priority,
                                           double minAmps) {
        return register(name, priority, Double.POSITIVE_INFINITY,
                minAmps);
    }

    /** Registers (or replaces) — for re-wiring between OpModes. */
    public synchronized CurrentBudget registerOrReplace(
            CurrentConsumer consumer) {
        Objects.requireNonNull(consumer, "consumer");
        consumers.put(consumer.getName(), consumer);
        if (!requests.containsKey(consumer.getName())) {
            requests.put(consumer.getName(), 0.0);
        }
        return this;
    }

    public synchronized boolean unregister(String name) {
        requests.remove(name);
        return consumers.remove(name) != null;
    }

    public synchronized boolean isRegistered(String name) {
        return consumers.containsKey(name);
    }

    public synchronized List<CurrentConsumer> getConsumers() {
        return new ArrayList<>(consumers.values());
    }

    /**
     * Sets {@code name}'s current demand in amps (sticky until
     * changed). Negative/non-finite demand is treated as 0 and
     * logged once per call site value change is not tracked — pass
     * sane numbers.
     */
    public synchronized CurrentBudget request(String name, double amps) {
        requireRegistered(name);
        double demand = Double.isFinite(amps) ? Math.max(0, amps) : 0;
        if (!Double.isFinite(amps)) {
            Logger.warn("CurrentBudget",
                    "non-finite request for '" + name + "' treated as 0A");
        }
        requests.put(name, demand);
        return this;
    }

    /** Demand from motor power via {@link #estimateAmps}. */
    public CurrentBudget requestPower(String name, double power,
                                      double stallAmps) {
        return request(name, estimateAmps(power, stallAmps));
    }

    public synchronized double getRequest(String name) {
        requireRegistered(name);
        return requests.get(name);
    }

    /** Zeroes every consumer's demand. Registrations stay. */
    public synchronized void clearRequests() {
        for (String name : requests.keySet()) {
            requests.put(name, 0.0);
        }
    }

    private void requireRegistered(String name) {
        if (!consumers.containsKey(name)) {
            throw new IllegalArgumentException(
                    "unknown current consumer '" + name
                            + "'; register it first (registered: "
                            + consumers.keySet() + ")");
        }
    }

    public synchronized void setBudgetAmps(double budgetAmps) {
        if (!(budgetAmps > 0) || !Double.isFinite(budgetAmps)) {
            throw new IllegalArgumentException("budgetAmps must be > 0");
        }
        this.budgetAmps = budgetAmps;
    }

    public synchronized double getBudgetAmps() { return budgetAmps; }

    /** Chainable {@link #setBudgetAmps}. */
    public CurrentBudget withBudgetAmps(double budgetAmps) {
        setBudgetAmps(budgetAmps);
        return this;
    }

    /**
     * Amps held back from allocation (hub, servos, sensors — draw
     * you do not budget per-mechanism).
     */
    public synchronized void setReserveAmps(double reserveAmps) {
        if (!(reserveAmps >= 0) || !Double.isFinite(reserveAmps)) {
            throw new IllegalArgumentException("reserveAmps must be >= 0");
        }
        this.reserveAmps = reserveAmps;
    }

    public synchronized double getReserveAmps() { return reserveAmps; }

    /** Chainable {@link #setReserveAmps}. */
    public CurrentBudget withReserveAmps(double reserveAmps) {
        setReserveAmps(reserveAmps);
        return this;
    }

    /**
     * Multiplier on the budget in [0, 1]; {@link PowerSystem}
     * drives this from the brownout state. 1 = full budget.
     */
    public synchronized void setDerateFactor(double derateFactor) {
        if (!(derateFactor >= 0 && derateFactor <= 1)) {
            throw new IllegalArgumentException(
                    "derateFactor must be in [0, 1]");
        }
        this.derateFactor = derateFactor;
    }

    public synchronized double getDerateFactor() { return derateFactor; }

    /** {@code max(0, budget − reserve) × derate}. */
    public synchronized double effectiveBudgetAmps() {
        return Math.max(0, budgetAmps - reserveAmps) * derateFactor;
    }

    /**
     * Shares the effective budget across current requests and
     * returns the immutable result (also kept as
     * {@link #getLastAllocation()} for telemetry/dashboard).
     */
    public synchronized Allocation allocate() {
        double effective = effectiveBudgetAmps();
        Map<String, Double> granted = new LinkedHashMap<>();
        Map<String, Double> demand = new LinkedHashMap<>();
        for (CurrentConsumer c : consumers.values()) {
            double want = Math.min(requests.get(c.getName()), c.getMaxAmps());
            demand.put(c.getName(), want);
            granted.put(c.getName(), 0.0);
        }
        double remaining = effective;

        // Floors first, highest priority first.
        for (CurrentPriority tier : CurrentPriority.values()) {
            for (CurrentConsumer c : consumers.values()) {
                if (c.getPriority() != tier || remaining <= 0) {
                    continue;
                }
                double floor = Math.min(
                        Math.min(c.getMinAmps(), demand.get(c.getName())),
                        remaining);
                if (floor > 0) {
                    granted.put(c.getName(), floor);
                    remaining -= floor;
                }
            }
        }

        // Then tier by tier, proportional to remaining demand.
        // Water-filling: repeat within a tier because caps can
        // leave current that the rest of the tier can still take.
        for (CurrentPriority tier : CurrentPriority.values()) {
            while (remaining > 1e-9) {
                double tierDemand = 0;
                for (CurrentConsumer c : consumers.values()) {
                    if (c.getPriority() == tier) {
                        tierDemand += Math.max(0,
                                demand.get(c.getName())
                                        - granted.get(c.getName()));
                    }
                }
                if (tierDemand <= 1e-9) {
                    break;
                }
                double share = Math.min(remaining, tierDemand);
                boolean progressed = false;
                for (CurrentConsumer c : consumers.values()) {
                    if (c.getPriority() != tier) {
                        continue;
                    }
                    double want = demand.get(c.getName())
                            - granted.get(c.getName());
                    if (want <= 1e-9) {
                        continue;
                    }
                    double give = Math.min(want,
                            share * want / tierDemand);
                    if (give > 1e-12) {
                        granted.put(c.getName(),
                                granted.get(c.getName()) + give);
                        remaining -= give;
                        progressed = true;
                    }
                }
                if (!progressed) {
                    break;
                }
            }
        }

        List<Allocation.Entry> entries = new ArrayList<>();
        for (CurrentConsumer c : consumers.values()) {
            entries.add(new Allocation.Entry(c.getName(), c.getPriority(),
                    requests.get(c.getName()), granted.get(c.getName())));
        }
        Allocation allocation = new Allocation(entries, budgetAmps,
                effective, derateFactor, nowNanos());
        lastAllocation = allocation;
        allocationCount++;
        if (allocation.isOverBudget()) {
            overBudgetCount++;
        }
        peakRequestedAmps = Math.max(peakRequestedAmps,
                allocation.getTotalRequestedAmps());
        return allocation;
    }

    /** Most recent allocation (empty until the first {@link #allocate()}). */
    public synchronized Allocation getLastAllocation() {
        return lastAllocation;
    }

    public synchronized long getAllocationCount() { return allocationCount; }
    /** Allocations where demand exceeded the effective budget. */
    public synchronized long getOverBudgetCount() { return overBudgetCount; }
    public synchronized double getPeakRequestedAmps() {
        return peakRequestedAmps;
    }

    /** One telemetry line: the last allocation's summary. */
    public String summary() {
        return getLastAllocation().summary();
    }

    /** Clears requests and statistics. Registrations and tuning stay. */
    public synchronized void reset() {
        clearRequests();
        allocationCount = 0;
        overBudgetCount = 0;
        peakRequestedAmps = 0;
        lastAllocation = Allocation.empty(budgetAmps,
                effectiveBudgetAmps(), derateFactor, nowNanos());
    }

    private long nowNanos() {
        Clock c = clock != null ? clock : Clock.getInstance();
        return c.nowNanos();
    }

    @Override public synchronized String toString() {
        return String.format(Locale.ROOT,
                "CurrentBudget{%.1fA, reserve %.1fA, derate %.2f, consumers %s}",
                budgetAmps, reserveAmps, derateFactor, consumers.keySet());
    }
}
