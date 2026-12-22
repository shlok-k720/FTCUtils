package com.rmsftc.utils.health;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.logger.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * The pre-match checklist runner: register {@link HealthCheck}s once
 * (battery, camera, encoders, alliance, …), then {@link #runAll()}
 * at OpMode init and read {@link PreflightReport#isReady()} /
 * {@link PreflightReport#summary()} on telemetry or the dashboard
 * Health page.
 *
 * <pre>
 * Preflight preflight = new Preflight()
 *         .add(HealthChecks.batteryVoltage(() -&gt; voltage.getVoltage()))
 *         .add(HealthChecks.booleanCheck("camera",
 *                 () -&gt; camera.isConnected(), "connected", "not connected"));
 * PreflightReport report = preflight.runAll();
 * telemetry.addLine(report.summary());
 * for (CheckResult problem : report.problems()) {
 *     telemetry.addLine(problem.line());
 * }
 * </pre>
 *
 * <p>Checks run sequentially on the caller's thread and must be
 * passive (see {@link HealthCheck}). A check that throws or returns
 * null becomes a {@code FAIL} result naming the problem — one broken
 * check never hides the rest of the checklist. Disabled checks
 * ({@link #setEnabled(String, boolean)} or {@code enabled() == false})
 * report {@code SKIPPED} without running.
 *
 * <p>Wire a {@link HealthFaultRegistry} with
 * {@link #setFaultRegistry(HealthFaultRegistry)} and each run raises
 * a {@code preflight:<name>} fault for warnings/failures (critical
 * for a required failure) and clears it when the check passes again,
 * so preflight problems show up in the same fault summary as
 * everything else. {@link HealthSystem} wires this for you.
 *
 * <p>Registration is expected at init; {@code runAll} snapshots the
 * check list, so registering from another thread mid-run is safe but
 * the new check waits for the next run.
 */
public final class Preflight {
    private final Clock clock;
    private final Map<String, HealthCheck> checks = new LinkedHashMap<>();
    private final Set<String> disabled = new HashSet<>();
    private volatile PreflightReport lastReport;
    private volatile HealthFaultRegistry faultRegistry;

    /** Uses the shared {@link Clock#getInstance()} at run time. */
    public Preflight() {
        this(null);
    }

    /** Uses {@code clock} for durations/timestamps (tests: a fake). */
    public Preflight(Clock clock) {
        this.clock = clock;
    }

    private long nowNanos() {
        return (clock != null ? clock : Clock.getInstance()).nowNanos();
    }

    /**
     * Registers a check. Names are unique: registering the same name
     * twice throws, because a silently-shadowed check is a check that
     * never runs. Use {@link #addOrReplace(HealthCheck)} to swap one.
     */
    public synchronized Preflight add(HealthCheck check) {
        Objects.requireNonNull(check, "check");
        String name = Objects.requireNonNull(check.name(), "check name");
        if (checks.containsKey(name)) {
            throw new IllegalStateException(
                    "a preflight check named '" + name + "' is already registered");
        }
        checks.put(name, check);
        return this;
    }

    /** Registers a check, replacing any check with the same name. */
    public synchronized Preflight addOrReplace(HealthCheck check) {
        Objects.requireNonNull(check, "check");
        checks.put(Objects.requireNonNull(check.name(), "check name"), check);
        return this;
    }

    /** Registers several checks at once; duplicate names throw as in {@link #add}. */
    public Preflight addAll(HealthCheck... checks) {
        Objects.requireNonNull(checks, "checks");
        for (HealthCheck check : checks) {
            add(check);
        }
        return this;
    }

    /** Convenience for {@code add(HealthChecks.of(name, body))}. */
    public Preflight add(String name, Callable<CheckResult> body) {
        return add(HealthChecks.of(name, body));
    }

    /** Removes a check; returns true when one was registered. */
    public synchronized boolean remove(String name) {
        disabled.remove(name);
        return checks.remove(name) != null;
    }

    /** Removes every check and forgets the last report. */
    public synchronized void clear() {
        checks.clear();
        disabled.clear();
        lastReport = null;
    }

    public synchronized List<HealthCheck> getChecks() {
        return new ArrayList<>(checks.values());
    }

    public synchronized List<String> getCheckNames() {
        return new ArrayList<>(checks.keySet());
    }

    public synchronized HealthCheck getCheck(String name) {
        return checks.get(name);
    }

    public synchronized int size() {
        return checks.size();
    }

    /** Enables/disables one check without unregistering it. */
    public synchronized void setEnabled(String name, boolean enabled) {
        if (!checks.containsKey(name)) {
            throw new IllegalArgumentException("no preflight check named '" + name + "'");
        }
        if (enabled) {
            disabled.remove(name);
        } else {
            disabled.add(name);
        }
    }

    public synchronized boolean isEnabled(String name) {
        HealthCheck check = checks.get(name);
        return check != null && check.enabled() && !disabled.contains(name);
    }

    /**
     * Raises/clears {@code preflight:<name>} faults on each
     * {@link #runAll()}. Null (the default) disables fault wiring.
     */
    public void setFaultRegistry(HealthFaultRegistry faultRegistry) {
        this.faultRegistry = faultRegistry;
    }

    public HealthFaultRegistry getFaultRegistry() {
        return faultRegistry;
    }

    /** Runs every check and returns (and remembers) the report. */
    public PreflightReport runAll() {
        List<HealthCheck> snapshot;
        Set<String> disabledSnapshot;
        synchronized (this) {
            snapshot = new ArrayList<>(checks.values());
            disabledSnapshot = new HashSet<>(disabled);
        }
        long start = nowNanos();
        List<CheckResult> results = new ArrayList<>(snapshot.size());
        for (HealthCheck check : snapshot) {
            results.add(runOne(check, disabledSnapshot.contains(check.name())));
        }
        long finish = nowNanos();
        PreflightReport report = new PreflightReport(results, finish, finish - start);
        lastReport = report;
        publishFaults(report);
        if (report.isReady()) {
            Logger.info("Preflight", report.summary());
        } else {
            Logger.warn("Preflight", report.summary());
        }
        return report;
    }

    /** Runs one registered check by name (does not touch the last report). */
    public CheckResult runOne(String name) {
        HealthCheck check;
        boolean isDisabled;
        synchronized (this) {
            check = checks.get(name);
            isDisabled = disabled.contains(name);
        }
        if (check == null) {
            throw new IllegalArgumentException("no preflight check named '" + name + "'");
        }
        return runOne(check, isDisabled);
    }

    /** Runs only the checks in one category; does not touch the last report. */
    public PreflightReport runCategory(String category) {
        List<HealthCheck> snapshot;
        Set<String> disabledSnapshot;
        synchronized (this) {
            snapshot = new ArrayList<>(checks.values());
            disabledSnapshot = new HashSet<>(disabled);
        }
        long start = nowNanos();
        List<CheckResult> results = new ArrayList<>();
        for (HealthCheck check : snapshot) {
            if (Objects.equals(category, check.category())) {
                results.add(runOne(check, disabledSnapshot.contains(check.name())));
            }
        }
        long finish = nowNanos();
        return new PreflightReport(results, finish, finish - start);
    }

    private CheckResult runOne(HealthCheck check, boolean isDisabled) {
        String name = check.name();
        if (isDisabled || !check.enabled()) {
            return CheckResult.skipped(name, "disabled")
                    .stamped(name, check.category(), check.required(), 0, nowNanos());
        }
        long start = nowNanos();
        CheckResult raw;
        try {
            raw = check.run();
            if (raw == null) {
                raw = CheckResult.fail(name, "check returned null");
            }
        } catch (Exception e) {
            String detail = e.getMessage();
            raw = CheckResult.fail(name, "check threw "
                    + e.getClass().getSimpleName()
                    + (detail == null || detail.isEmpty() ? "" : ": " + detail));
            Logger.error("Preflight", "check '" + name + "' threw", e);
        }
        long finish = nowNanos();
        return raw.stamped(name, check.category(), check.required(),
                finish - start, finish);
    }

    private void publishFaults(PreflightReport report) {
        HealthFaultRegistry registry = faultRegistry;
        if (registry == null) {
            return;
        }
        for (CheckResult result : report.getResults()) {
            String code = "preflight:" + result.getName();
            switch (result.getStatus()) {
                case FAIL:
                    registry.raise(code,
                            result.isRequired()
                                    ? FaultSeverity.CRITICAL : FaultSeverity.WARNING,
                            result.getMessage());
                    break;
                case WARN:
                    registry.raise(code, FaultSeverity.WARNING, result.getMessage());
                    break;
                case PASS:
                case SKIPPED:
                    registry.clear(code);
                    break;
                default:
                    break; // UNKNOWN: leave any existing fault as it is.
            }
        }
    }

    /** The most recent {@link #runAll()} report, or null if never run. */
    public PreflightReport getLastReport() {
        return lastReport;
    }

    public boolean hasRun() {
        return lastReport != null;
    }

    /** Forgets the last report (new OpMode, checks re-registered). */
    public void clearLastReport() {
        lastReport = null;
    }
}
