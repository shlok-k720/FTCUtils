package com.rmsftc.utils.health;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.logger.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Ticks every registered {@link HealthMonitor} once per loop and
 * remembers the latest readings:
 *
 * <pre>
 * MonitorRegistry monitors = new MonitorRegistry()
 *         .add(Monitors.batteryVoltage(() -&gt; voltage.getVoltage()))
 *         .add(new LoopMonitor("loop", 25, 50));
 * // in the OpMode loop:
 * monitors.updateAll();
 * telemetry.addLine(monitors.summary());
 * </pre>
 *
 * <p>A monitor that throws or returns null becomes a {@code FAIL}
 * reading naming the problem; the rest still tick. Wire a
 * {@link HealthFaultRegistry} with
 * {@link #setFaultRegistry(HealthFaultRegistry)} and status
 * <em>transitions</em> raise/clear {@code monitor:<name>} faults
 * (critical on {@code FAIL}; warnings only when
 * {@link #setRaiseFaultsOnWarn(boolean)} is on) — transitions only,
 * so a monitor sitting in {@code FAIL} for a whole match raises its
 * fault once, not once per loop. {@link HealthSystem} wires this
 * for you.
 */
public final class MonitorRegistry {
    private final Clock clock;
    private final Map<String, HealthMonitor> monitors = new LinkedHashMap<>();
    private final Map<String, MonitorReading> lastReadings = new LinkedHashMap<>();
    private final Map<String, HealthStatus> lastStatuses = new LinkedHashMap<>();
    private volatile HealthFaultRegistry faultRegistry;
    private volatile boolean raiseFaultsOnWarn;

    /** Uses the shared {@link Clock#getInstance()} at tick time. */
    public MonitorRegistry() {
        this(null);
    }

    /** Uses {@code clock} for tick timestamps (tests: a fake). */
    public MonitorRegistry(Clock clock) {
        this.clock = clock;
    }

    private long nowNanos() {
        return (clock != null ? clock : Clock.getInstance()).nowNanos();
    }

    /**
     * Registers a monitor. Names are unique: a duplicate throws
     * rather than silently shadowing the first monitor. Use
     * {@link #addOrReplace(HealthMonitor)} to swap one.
     */
    public synchronized MonitorRegistry add(HealthMonitor monitor) {
        Objects.requireNonNull(monitor, "monitor");
        String name = Objects.requireNonNull(monitor.name(), "monitor name");
        if (monitors.containsKey(name)) {
            throw new IllegalStateException(
                    "a monitor named '" + name + "' is already registered");
        }
        monitors.put(name, monitor);
        return this;
    }

    /** Registers a monitor, replacing any monitor with the same name. */
    public synchronized MonitorRegistry addOrReplace(HealthMonitor monitor) {
        Objects.requireNonNull(monitor, "monitor");
        String name = Objects.requireNonNull(monitor.name(), "monitor name");
        monitors.put(name, monitor);
        lastReadings.remove(name);
        lastStatuses.remove(name);
        return this;
    }

    /** Registers several monitors at once; duplicate names throw as in {@link #add}. */
    public MonitorRegistry addAll(HealthMonitor... monitors) {
        Objects.requireNonNull(monitors, "monitors");
        for (HealthMonitor monitor : monitors) {
            add(monitor);
        }
        return this;
    }

    /** Removes a monitor and its last reading; true when one existed. */
    public synchronized boolean remove(String name) {
        lastReadings.remove(name);
        lastStatuses.remove(name);
        boolean existed = monitors.remove(name) != null;
        if (existed && faultRegistry != null) {
            faultRegistry.clear("monitor:" + name);
        }
        return existed;
    }

    /** Removes every monitor and reading (faults are cleared too). */
    public synchronized void clear() {
        List<String> names = new ArrayList<>(monitors.keySet());
        monitors.clear();
        lastReadings.clear();
        lastStatuses.clear();
        if (faultRegistry != null) {
            for (String name : names) {
                faultRegistry.clear("monitor:" + name);
            }
        }
    }

    public synchronized List<HealthMonitor> getMonitors() {
        return new ArrayList<>(monitors.values());
    }

    public synchronized List<String> getMonitorNames() {
        return new ArrayList<>(monitors.keySet());
    }

    public synchronized HealthMonitor getMonitor(String name) {
        return monitors.get(name);
    }

    public synchronized int size() {
        return monitors.size();
    }

    /** Raises/clears {@code monitor:<name>} faults on transitions. */
    public void setFaultRegistry(HealthFaultRegistry faultRegistry) {
        this.faultRegistry = faultRegistry;
    }

    public HealthFaultRegistry getFaultRegistry() {
        return faultRegistry;
    }

    /** Also raise a WARNING fault while a monitor sits in WARN. Default off. */
    public void setRaiseFaultsOnWarn(boolean raiseFaultsOnWarn) {
        this.raiseFaultsOnWarn = raiseFaultsOnWarn;
    }

    public boolean isRaiseFaultsOnWarn() {
        return raiseFaultsOnWarn;
    }

    /** Ticks every monitor at the registry clock's now. */
    public List<MonitorReading> updateAll() {
        return updateAll(nowNanos());
    }

    /** Ticks every monitor at {@code nowNanos}; returns the readings. */
    public List<MonitorReading> updateAll(long nowNanos) {
        List<HealthMonitor> snapshot;
        synchronized (this) {
            snapshot = new ArrayList<>(monitors.values());
        }
        List<MonitorReading> readings = new ArrayList<>(snapshot.size());
        for (HealthMonitor monitor : snapshot) {
            MonitorReading reading = tick(monitor, nowNanos);
            readings.add(reading);
            HealthStatus previous;
            synchronized (this) {
                previous = lastStatuses.put(monitor.name(), reading.getStatus());
                lastReadings.put(monitor.name(), reading);
            }
            publishFault(monitor.name(), previous, reading);
        }
        return readings;
    }

    /** Ticks one monitor by name and returns its reading. */
    public MonitorReading updateOne(String name) {
        return updateOne(name, nowNanos());
    }

    public MonitorReading updateOne(String name, long nowNanos) {
        HealthMonitor monitor;
        synchronized (this) {
            monitor = monitors.get(name);
        }
        if (monitor == null) {
            throw new IllegalArgumentException("no monitor named '" + name + "'");
        }
        MonitorReading reading = tick(monitor, nowNanos);
        HealthStatus previous;
        synchronized (this) {
            previous = lastStatuses.put(name, reading.getStatus());
            lastReadings.put(name, reading);
        }
        publishFault(name, previous, reading);
        return reading;
    }

    private MonitorReading tick(HealthMonitor monitor, long nowNanos) {
        MonitorReading raw;
        try {
            raw = monitor.update(nowNanos);
            if (raw == null) {
                raw = MonitorReading.fail(monitor.name(), Double.NaN, "",
                        "monitor returned null");
            }
        } catch (Exception e) {
            String detail = e.getMessage();
            raw = MonitorReading.fail(monitor.name(), Double.NaN, "",
                    "monitor threw " + e.getClass().getSimpleName()
                            + (detail == null || detail.isEmpty() ? "" : ": " + detail));
            Logger.error("Health", "monitor '" + monitor.name() + "' threw", e);
        }
        return raw.stamped(monitor.name(), monitor.category(), nowNanos);
    }

    private void publishFault(String name, HealthStatus previous, MonitorReading reading) {
        HealthFaultRegistry registry = faultRegistry;
        if (registry == null || previous == reading.getStatus()) {
            return;
        }
        String code = "monitor:" + name;
        switch (reading.getStatus()) {
            case FAIL:
                registry.raise(code, FaultSeverity.CRITICAL, reading.line());
                break;
            case WARN:
                if (raiseFaultsOnWarn) {
                    registry.raise(code, FaultSeverity.WARNING, reading.line());
                } else {
                    registry.clear(code);
                }
                break;
            case PASS:
                registry.clear(code);
                break;
            default:
                break; // UNKNOWN/SKIPPED: leave any existing fault as it is.
        }
    }

    /** Latest readings in registration order; empty before the first tick. */
    public synchronized List<MonitorReading> getReadings() {
        List<MonitorReading> readings = new ArrayList<>();
        for (String name : monitors.keySet()) {
            MonitorReading reading = lastReadings.get(name);
            if (reading != null) {
                readings.add(reading);
            }
        }
        return readings;
    }

    /** The latest reading for one monitor, or null before its first tick. */
    public synchronized MonitorReading getReading(String name) {
        return lastReadings.get(name);
    }

    /** Worst status among the latest readings; UNKNOWN before any tick. */
    public synchronized HealthStatus overallStatus() {
        if (lastReadings.isEmpty()) {
            return HealthStatus.UNKNOWN;
        }
        HealthStatus worst = null;
        for (MonitorReading reading : lastReadings.values()) {
            worst = worst == null ? reading.getStatus()
                    : HealthStatus.worst(worst, reading.getStatus());
        }
        return worst == null ? HealthStatus.UNKNOWN : worst;
    }

    /** Readings a human should look at: warnings and failures. */
    public synchronized List<MonitorReading> problems() {
        List<MonitorReading> problems = new ArrayList<>();
        for (MonitorReading reading : getReadings()) {
            if (reading.isProblem()) {
                problems.add(reading);
            }
        }
        return problems;
    }

    /**
     * One telemetry-ready line:
     * {@code "Monitors: PASS (3 ok)"} or
     * {@code "Monitors: WARN — battery 11.80 V, loop 31.00 ms"}.
     */
    public synchronized String summary() {
        if (monitors.isEmpty()) {
            return "Monitors: none registered";
        }
        if (lastReadings.isEmpty()) {
            return "Monitors: not ticked yet (" + monitors.size() + " registered)";
        }
        HealthStatus overall = overallStatus();
        StringBuilder out = new StringBuilder("Monitors: ").append(overall.name());
        List<MonitorReading> problems = problems();
        if (problems.isEmpty()) {
            out.append(" (").append(lastReadings.size()).append(" ok)");
        } else {
            out.append(" — ");
            for (int i = 0; i < problems.size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                out.append(problems.get(i).line());
            }
        }
        return out.toString();
    }

    /** Resets every monitor's state and forgets the readings. */
    public synchronized void reset() {
        for (HealthMonitor monitor : monitors.values()) {
            monitor.reset();
        }
        lastReadings.clear();
        lastStatuses.clear();
    }
}
