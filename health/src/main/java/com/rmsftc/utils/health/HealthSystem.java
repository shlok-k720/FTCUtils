package com.rmsftc.utils.health;

import com.rmsftc.utils.Clock;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One object holding the robot's whole health picture: the
 * {@link Preflight} checklist, the {@link HealthFaultRegistry}, and
 * the {@link MonitorRegistry}, wired together so preflight failures
 * and monitor failures raise faults in the same registry the driver
 * station and dashboard already read.
 *
 * <pre>
 * HealthSystem health = HealthSystem.shared();
 * health.preflight()
 *         .add(HealthChecks.batteryVoltage(() -&gt; voltage.getVoltage()))
 *         .add(HealthChecks.booleanCheck("camera",
 *                 () -&gt; camera.isConnected(), "connected", "not connected"));
 * health.monitors()
 *         .add(Monitors.batteryVoltage(() -&gt; voltage.getVoltage()))
 *         .add(new LoopMonitor("loop", 25, 50));
 *
 * // at init:
 * telemetry.addLine(health.runPreflight().summary());
 * // in the loop:
 * health.updateMonitors();
 * telemetry.addLine(health.summary());
 * </pre>
 *
 * <p>{@link #shared()} is the process-wide instance the dashboard
 * {@code HealthPage} shows by default; construct your own for tests
 * or a subsystem that wants an isolated picture, and pass it to the
 * page explicitly. All three parts share one clock (the shared core
 * {@code Clock} unless one is given), so timestamps line up.
 */
public final class HealthSystem {
    private static volatile HealthSystem shared;

    private final Preflight preflight;
    private final HealthFaultRegistry faults;
    private final MonitorRegistry monitors;

    /** Shared clock, faults mirrored into {@code Logger.faults()}. */
    public HealthSystem() {
        this(null, true);
    }

    /** Explicit clock (tests: a fake); faults mirrored to the logger. */
    public HealthSystem(Clock clock) {
        this(clock, true);
    }

    /**
     * Explicit clock and logger-mirroring choice. Pass
     * {@code mirrorFaultsToLogger == false} for an isolated system
     * that leaves {@code Logger.faults()} untouched.
     */
    public HealthSystem(Clock clock, boolean mirrorFaultsToLogger) {
        this.faults = new HealthFaultRegistry(clock, mirrorFaultsToLogger);
        this.preflight = new Preflight(clock);
        this.monitors = new MonitorRegistry(clock);
        wire();
    }

    /** Assembles a system from existing parts and wires fault raising. */
    public HealthSystem(Preflight preflight, HealthFaultRegistry faults,
                        MonitorRegistry monitors) {
        this.preflight = Objects.requireNonNull(preflight, "preflight");
        this.faults = Objects.requireNonNull(faults, "faults");
        this.monitors = Objects.requireNonNull(monitors, "monitors");
        wire();
    }

    private void wire() {
        preflight.setFaultRegistry(faults);
        monitors.setFaultRegistry(faults);
    }

    /** The process-wide system the dashboard Health page shows by default. */
    public static HealthSystem shared() {
        HealthSystem current = shared;
        if (current == null) {
            synchronized (HealthSystem.class) {
                current = shared;
                if (current == null) {
                    current = new HealthSystem();
                    shared = current;
                }
            }
        }
        return current;
    }

    /** Replaces the shared system (tests, a fresh OpMode wiring). */
    public static void setShared(HealthSystem system) {
        synchronized (HealthSystem.class) {
            shared = system;
        }
    }

    /** Forgets the shared system; the next {@link #shared()} builds a fresh one. */
    public static void resetShared() {
        setShared(null);
    }

    public Preflight preflight() {
        return preflight;
    }

    public HealthFaultRegistry faults() {
        return faults;
    }

    public MonitorRegistry monitors() {
        return monitors;
    }

    /** Runs the preflight checklist; failures raise faults. */
    public PreflightReport runPreflight() {
        return preflight.runAll();
    }

    /** Ticks every monitor once; call it in the OpMode loop. */
    public List<MonitorReading> updateMonitors() {
        return monitors.updateAll();
    }

    /** Ticks every monitor at an explicit timestamp (tests, sims). */
    public List<MonitorReading> updateMonitors(long nowNanos) {
        return monitors.updateAll(nowNanos);
    }

    /**
     * The whole-robot status: the worst of the last preflight report
     * (when one has run), the active faults (acknowledged counting
     * one step lower), and the latest monitor readings (when ticked).
     * {@code UNKNOWN} when nothing has run or ticked yet and no fault
     * is active — an unexamined robot is not a healthy robot.
     */
    public HealthStatus overallStatus() {
        HealthStatus worst = null;
        PreflightReport report = preflight.getLastReport();
        if (report != null) {
            worst = report.getOverallStatus();
        }
        if (faults.hasActiveFaults()) {
            HealthStatus faultStatus = faults.effectiveStatus();
            worst = worst == null ? faultStatus
                    : HealthStatus.worst(worst, faultStatus);
        }
        if (!monitors.getReadings().isEmpty()) {
            HealthStatus monitorStatus = monitors.overallStatus();
            worst = worst == null ? monitorStatus
                    : HealthStatus.worst(worst, monitorStatus);
        }
        return worst == null ? HealthStatus.UNKNOWN : worst;
    }

    /**
     * Safe to run a match: preflight has run and is ready, and no
     * unacknowledged critical fault is active. Monitor warnings do
     * not block readiness (they are live state, not a gate), but a
     * monitor {@code FAIL} raises a critical fault, which does.
     */
    public boolean isReady() {
        PreflightReport report = preflight.getLastReport();
        if (report == null || !report.isReady()) {
            return false;
        }
        for (HealthFault fault : faults.activeFaults()) {
            if (fault.getSeverity() == FaultSeverity.CRITICAL
                    && !fault.isAcknowledged()) {
                return false;
            }
        }
        return true;
    }

    /**
     * One telemetry-ready line:
     * {@code "Health: WARN, ready (preflight READY, faults 1 active, monitors WARN)"}.
     */
    public String summary() {
        PreflightReport report = preflight.getLastReport();
        StringBuilder out = new StringBuilder("Health: ")
                .append(overallStatus().name())
                .append(isReady() ? ", ready" : ", NOT ready")
                .append(" (preflight ")
                .append(report == null ? "not run"
                        : report.isReady() ? "READY" : "NOT READY")
                .append(", faults ").append(faults.activeCount()).append(" active")
                .append(", monitors ").append(monitors.overallStatus().name())
                .append(')');
        return out.toString();
    }

    /**
     * The full picture as telemetry lines: overall summary, preflight
     * problems, active faults, and monitor problems. Passes are
     * summarized, not listed — the dashboard page shows everything.
     */
    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        lines.add(summary());
        PreflightReport report = preflight.getLastReport();
        if (report != null) {
            lines.add(report.summary());
            for (CheckResult problem : report.problems()) {
                lines.add("  " + problem.line());
            }
        }
        lines.add(faults.summary());
        for (HealthFault fault : faults.activeFaults()) {
            lines.add("  " + fault.line());
        }
        lines.add(monitors.summary());
        return lines;
    }

    /**
     * Clears live state for a new OpMode/run — faults cleared,
     * monitors reset, last preflight report forgotten — while keeping
     * every registered check, monitor, and fault definition.
     */
    public void clearState() {
        faults.clearAll();
        monitors.reset();
        preflight.clearLastReport();
    }
}
