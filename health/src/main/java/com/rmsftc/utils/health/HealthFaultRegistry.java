package com.rmsftc.utils.health;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.logger.Logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The typed fault registry: "what is wrong with the robot right now",
 * with severity, source, counts, acknowledgement, listeners, and a
 * bounded event history.
 *
 * <pre>
 * HealthFaultRegistry faults = health.faults();
 * faults.register(FaultDefinition.of("shooter-jam", FaultSeverity.CRITICAL,
 *         "shooter", "Ball stuck at the ramp"));
 * faults.raise("shooter-jam", "velocity 0 at power 0.8");
 * faults.clear("shooter-jam");
 * telemetry.addLine(faults.summary());
 * </pre>
 *
 * <p>Re-raising an active fault only increments its count (a loop
 * re-raising every iteration must not spam the log); the transitions
 * are what log and what {@link FaultListener}s hear about as
 * {@code RAISED}/{@code CLEARED}. {@link #acknowledge(String)} marks
 * an active fault as seen: it stays listed but counts one severity
 * step lower toward {@link #effectiveStatus()}.
 *
 * <p><b>Relationship to {@code Logger.faults()}:</b> the logger
 * module's registry is the simple named-fault counter behind
 * {@code Logger.faults().summary()}. This registry is the richer
 * health-side source of truth and, by default, <em>mirrors</em>
 * raises/clears into {@code Logger.faults()} so existing telemetry
 * lines and log files keep working unchanged. Construct with
 * {@code mirrorToLogger == false} for an isolated registry (tests, a
 * subsystem with its own summary). Raising directly through
 * {@code Logger.faults()} bypasses severity/acknowledgement here —
 * pick this registry as the one raise sites use.
 *
 * <p>Thread-safe; listeners run outside the lock on the caller's
 * thread and their failures are isolated.
 */
public final class HealthFaultRegistry {
    /** Events kept in {@link #history()}; oldest drop first. */
    public static final int HISTORY_CAPACITY = 200;

    private final Clock clock;
    private final boolean mirrorToLogger;
    private final Map<String, FaultDefinition> definitions = new LinkedHashMap<>();
    private final Map<String, MutableFault> faults = new LinkedHashMap<>();
    private final List<FaultListener> listeners = new ArrayList<>();
    private final Deque<FaultEvent> history = new ArrayDeque<>();
    private long totalRaises;
    private long listenerFailures;

    /** Mirrors into {@code Logger.faults()}, shared clock. */
    public HealthFaultRegistry() {
        this(null, true);
    }

    /** Shared clock; {@code mirrorToLogger} as documented above. */
    public HealthFaultRegistry(boolean mirrorToLogger) {
        this(null, mirrorToLogger);
    }

    /** Explicit clock (tests: a fake) and mirroring choice. */
    public HealthFaultRegistry(Clock clock, boolean mirrorToLogger) {
        this.clock = clock;
        this.mirrorToLogger = mirrorToLogger;
    }

    public boolean isMirroringToLogger() {
        return mirrorToLogger;
    }

    private long nowNanos() {
        return (clock != null ? clock : Clock.getInstance()).nowNanos();
    }

    private static final class MutableFault {
        final String code;
        FaultSeverity severity;
        String source = "";
        String description = "";
        String detail;
        boolean active;
        boolean acknowledged;
        long count;
        long firstRaisedNanos;
        long lastRaisedNanos;
        long activeSinceNanos;
        long lastClearedNanos;

        MutableFault(String code, FaultSeverity severity) {
            this.code = code;
            this.severity = severity;
        }

        HealthFault snapshot() {
            return new HealthFault(code, severity, source, description, detail,
                    active, acknowledged, count, firstRaisedNanos,
                    lastRaisedNanos, activeSinceNanos, lastClearedNanos);
        }
    }

    // ------------------------------------------------------------------
    // Definitions
    // ------------------------------------------------------------------

    /**
     * Registers what a code means (severity/source/description).
     * Re-registering replaces the definition and updates any existing
     * fault's severity/source/description to match.
     */
    public synchronized HealthFaultRegistry register(FaultDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        definitions.put(definition.getCode(), definition);
        MutableFault fault = faults.get(definition.getCode());
        if (fault != null) {
            fault.severity = definition.getSeverity();
            fault.source = definition.getSource();
            fault.description = definition.getDescription();
        }
        return this;
    }

    /** Registers a fault code and severity, no source/description. */
    public HealthFaultRegistry register(String code, FaultSeverity severity) {
        return register(FaultDefinition.of(code, severity));
    }

    /** Registers a fault code with severity, owning subsystem, and description. */
    public HealthFaultRegistry register(String code, FaultSeverity severity,
                                        String source, String description) {
        return register(FaultDefinition.of(code, severity, source, description));
    }

    /** The registered definition for a code, or null. */
    public synchronized FaultDefinition getDefinition(String code) {
        return definitions.get(code);
    }

    public synchronized List<FaultDefinition> getDefinitions() {
        return new ArrayList<>(definitions.values());
    }

    // ------------------------------------------------------------------
    // Raise / clear / acknowledge
    // ------------------------------------------------------------------

    /** Raises a fault at its registered severity (default WARNING). */
    public HealthFault raise(String code) {
        return raise(code, null, null);
    }

    /** Raises a fault with detail, at its registered severity. */
    public HealthFault raise(String code, String detail) {
        return raise(code, null, detail);
    }

    /** Raises a fault at an explicit severity (overrides the definition's). */
    public HealthFault raise(String code, FaultSeverity severity, String detail) {
        Objects.requireNonNull(code, "code");
        if (code.trim().isEmpty()) {
            throw new IllegalArgumentException("fault code must not be blank");
        }
        HealthFault snapshot;
        FaultEvent.Type type;
        long now = nowNanos();
        synchronized (this) {
            MutableFault fault = faults.get(code);
            if (fault == null) {
                FaultDefinition definition = definitions.get(code);
                fault = new MutableFault(code,
                        severity != null ? severity
                                : definition != null ? definition.getSeverity()
                                : FaultSeverity.WARNING);
                if (definition != null) {
                    fault.source = definition.getSource();
                    fault.description = definition.getDescription();
                }
                fault.firstRaisedNanos = now;
                faults.put(code, fault);
            } else if (severity != null) {
                fault.severity = severity;
            }
            type = fault.active ? FaultEvent.Type.REPEATED : FaultEvent.Type.RAISED;
            if (!fault.active) {
                fault.activeSinceNanos = now;
                fault.acknowledged = false;
            }
            fault.active = true;
            fault.count++;
            fault.lastRaisedNanos = now;
            if (detail != null) {
                fault.detail = detail;
            }
            totalRaises++;
            snapshot = fault.snapshot();
        }
        if (mirrorToLogger) {
            Logger.faults().raise(code, detail);
        }
        if (type == FaultEvent.Type.RAISED) {
            logTransition(snapshot, true);
        }
        publish(new FaultEvent(type, snapshot, now));
        return snapshot;
    }

    public HealthFault raiseCritical(String code, String detail) {
        return raise(code, FaultSeverity.CRITICAL, detail);
    }

    public HealthFault raiseWarning(String code, String detail) {
        return raise(code, FaultSeverity.WARNING, detail);
    }

    public HealthFault raiseInfo(String code, String detail) {
        return raise(code, FaultSeverity.INFO, detail);
    }

    /**
     * Clears a fault. Returns true when it was active; clearing an
     * unknown or already-cleared fault is a no-op returning false.
     */
    public boolean clear(String code) {
        Objects.requireNonNull(code, "code");
        HealthFault snapshot;
        long now = nowNanos();
        synchronized (this) {
            MutableFault fault = faults.get(code);
            if (fault == null || !fault.active) {
                return false;
            }
            fault.active = false;
            fault.acknowledged = false;
            fault.activeSinceNanos = 0;
            fault.lastClearedNanos = now;
            snapshot = fault.snapshot();
        }
        if (mirrorToLogger) {
            Logger.faults().clear(code);
        }
        logTransition(snapshot, false);
        publish(new FaultEvent(FaultEvent.Type.CLEARED, snapshot, now));
        return true;
    }

    /** Clears every active fault. Returns how many were active. */
    public int clearAll() {
        List<String> active = new ArrayList<>();
        synchronized (this) {
            for (MutableFault fault : faults.values()) {
                if (fault.active) {
                    active.add(fault.code);
                }
            }
        }
        for (String code : active) {
            clear(code);
        }
        return active.size();
    }

    /** Clears every active fault from one source/subsystem. */
    public int clearSource(String source) {
        List<String> active = new ArrayList<>();
        synchronized (this) {
            for (MutableFault fault : faults.values()) {
                if (fault.active && Objects.equals(source, fault.source)) {
                    active.add(fault.code);
                }
            }
        }
        for (String code : active) {
            clear(code);
        }
        return active.size();
    }

    /**
     * Marks an active fault as seen by a human. Returns true when it
     * was active and not already acknowledged.
     */
    public boolean acknowledge(String code) {
        Objects.requireNonNull(code, "code");
        HealthFault snapshot;
        long now = nowNanos();
        synchronized (this) {
            MutableFault fault = faults.get(code);
            if (fault == null || !fault.active || fault.acknowledged) {
                return false;
            }
            fault.acknowledged = true;
            snapshot = fault.snapshot();
        }
        Logger.info("Fault", "acknowledged '" + code + "'");
        publish(new FaultEvent(FaultEvent.Type.ACKNOWLEDGED, snapshot, now));
        return true;
    }

    /** Acknowledges every active fault. Returns how many changed. */
    public int acknowledgeAll() {
        List<String> active = new ArrayList<>();
        synchronized (this) {
            for (MutableFault fault : faults.values()) {
                if (fault.active && !fault.acknowledged) {
                    active.add(fault.code);
                }
            }
        }
        int changed = 0;
        for (String code : active) {
            if (acknowledge(code)) {
                changed++;
            }
        }
        return changed;
    }

    private void logTransition(HealthFault fault, boolean raised) {
        // When mirroring, Logger.faults() already logs the transition
        // at WARN/INFO; only a critical raise earns its own ERROR line
        // so severity is visible in the log. Without mirroring, this
        // registry logs every transition itself.
        if (raised) {
            String text = "raised '" + fault.getCode() + "'"
                    + (fault.getDetail() == null ? "" : ": " + fault.getDetail())
                    + " (x" + fault.getCount() + ")";
            if (fault.getSeverity() == FaultSeverity.CRITICAL) {
                Logger.error("Fault", text);
            } else if (!mirrorToLogger) {
                if (fault.getSeverity() == FaultSeverity.WARNING) {
                    Logger.warn("Fault", text);
                } else {
                    Logger.info("Fault", text);
                }
            }
        } else if (!mirrorToLogger) {
            Logger.info("Fault", "cleared '" + fault.getCode()
                    + "' (x" + fault.getCount() + ")");
        }
    }

    // ------------------------------------------------------------------
    // Queries
    // ------------------------------------------------------------------

    public synchronized boolean isActive(String code) {
        MutableFault fault = faults.get(Objects.requireNonNull(code, "code"));
        return fault != null && fault.active;
    }

    /** Raise count for a code, 0 when never raised. */
    public synchronized long count(String code) {
        MutableFault fault = faults.get(Objects.requireNonNull(code, "code"));
        return fault == null ? 0 : fault.count;
    }

    /** Snapshot of one fault, or null when never raised. */
    public synchronized HealthFault getFault(String code) {
        MutableFault fault = faults.get(Objects.requireNonNull(code, "code"));
        return fault == null ? null : fault.snapshot();
    }

    /** Every fault ever raised, in first-raise order. */
    public synchronized List<HealthFault> getFaults() {
        List<HealthFault> snapshots = new ArrayList<>();
        for (MutableFault fault : faults.values()) {
            snapshots.add(fault.snapshot());
        }
        return snapshots;
    }

    /** Currently active faults, worst severity first, then first-raise order. */
    public synchronized List<HealthFault> activeFaults() {
        List<HealthFault> active = new ArrayList<>();
        for (MutableFault fault : faults.values()) {
            if (fault.active) {
                active.add(fault.snapshot());
            }
        }
        active.sort((a, b) -> Integer.compare(
                b.getSeverity().rank(), a.getSeverity().rank()));
        return active;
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

    public synchronized int activeCount(FaultSeverity severity) {
        int active = 0;
        for (MutableFault fault : faults.values()) {
            if (fault.active && fault.severity == severity) {
                active++;
            }
        }
        return active;
    }

    public boolean hasActiveFaults() {
        return activeCount() > 0;
    }

    public boolean hasCriticalFault() {
        return activeCount(FaultSeverity.CRITICAL) > 0;
    }

    /** Worst severity among active faults, or null when none are active. */
    public synchronized FaultSeverity worstActiveSeverity() {
        FaultSeverity worst = null;
        for (MutableFault fault : faults.values()) {
            if (fault.active) {
                worst = FaultSeverity.worst(worst, fault.severity);
            }
        }
        return worst;
    }

    /**
     * The system status these faults imply: worst
     * {@link HealthFault#effectiveStatus()} among active faults
     * (acknowledged faults count one step lower), {@code PASS} when
     * nothing is active.
     */
    public synchronized HealthStatus effectiveStatus() {
        HealthStatus worst = HealthStatus.PASS;
        for (MutableFault fault : faults.values()) {
            if (fault.active) {
                worst = HealthStatus.worst(worst, fault.snapshot().effectiveStatus());
            }
        }
        return worst;
    }

    /** Total raises across all faults, ever (until {@link #reset()}). */
    public synchronized long totalRaises() {
        return totalRaises;
    }

    /**
     * One telemetry-ready line:
     * {@code "Faults: none active (3 raised total)"} or
     * {@code "Faults: 2 active: CRITICAL shooter-jam x3, WARNING camera-lost x1 (4 raised total)"}.
     */
    public String summary() {
        List<HealthFault> active = activeFaults();
        StringBuilder out = new StringBuilder("Faults: ");
        if (active.isEmpty()) {
            out.append("none active");
        } else {
            out.append(active.size()).append(" active: ");
            for (int i = 0; i < active.size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                HealthFault fault = active.get(i);
                out.append(fault.getSeverity().name()).append(' ')
                        .append(fault.getCode()).append(" x").append(fault.getCount());
                if (fault.isAcknowledged()) {
                    out.append(" (ack)");
                }
            }
        }
        synchronized (this) {
            out.append(" (").append(totalRaises).append(" raised total)");
        }
        return out.toString();
    }

    // ------------------------------------------------------------------
    // Listeners and history
    // ------------------------------------------------------------------

    public synchronized void addListener(FaultListener listener) {
        Objects.requireNonNull(listener, "listener");
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public synchronized boolean removeListener(FaultListener listener) {
        return listeners.remove(listener);
    }

    /** How many listener calls have thrown (isolated, never propagated). */
    public synchronized long getListenerFailureCount() {
        return listenerFailures;
    }

    /** Recent transitions, oldest first, capped at {@link #HISTORY_CAPACITY}. */
    public synchronized List<FaultEvent> history() {
        return new ArrayList<>(history);
    }

    /** The most recent {@code limit} transitions, oldest first. */
    public synchronized List<FaultEvent> history(int limit) {
        List<FaultEvent> all = new ArrayList<>(history);
        if (limit <= 0) {
            return new ArrayList<>();
        }
        return limit >= all.size() ? all
                : new ArrayList<>(all.subList(all.size() - limit, all.size()));
    }

    private void publish(FaultEvent event) {
        List<FaultListener> snapshot;
        synchronized (this) {
            history.addLast(event);
            while (history.size() > HISTORY_CAPACITY) {
                history.removeFirst();
            }
            snapshot = new ArrayList<>(listeners);
        }
        for (FaultListener listener : snapshot) {
            try {
                listener.onFaultEvent(event);
            } catch (RuntimeException e) {
                synchronized (this) {
                    listenerFailures++;
                }
                Logger.error("Fault", "fault listener threw on " + event, e);
            }
        }
    }

    /**
     * Forgets every fault, count, and history entry (definitions and
     * listeners stay). Mirrored faults are cleared in
     * {@code Logger.faults()} too, so the two summaries stay in step.
     */
    public void reset() {
        List<String> active = new ArrayList<>();
        synchronized (this) {
            for (MutableFault fault : faults.values()) {
                if (fault.active) {
                    active.add(fault.code);
                }
            }
            faults.clear();
            history.clear();
            totalRaises = 0;
        }
        if (mirrorToLogger) {
            for (String code : active) {
                Logger.faults().clear(code);
            }
        }
    }
}
