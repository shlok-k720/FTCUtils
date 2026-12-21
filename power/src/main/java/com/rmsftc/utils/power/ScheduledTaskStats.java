package com.rmsftc.utils.power;

import java.util.Locale;

/**
 * Immutable snapshot of one {@link HardwareScheduler} task: its
 * schedule (kind, period, phase, priority, enabled) and what has
 * actually happened (runs, deferrals, failures, durations).
 * Durations in milliseconds.
 */
public final class ScheduledTaskStats {
    private final String name;
    private final TaskKind kind;
    private final int periodLoops;
    private final int phase;
    private final int priority;
    private final boolean enabled;
    private final boolean oneShot;
    private final long runCount;
    private final long deferredCount;
    private final long failureCount;
    private final double lastDurationMillis;
    private final double meanDurationMillis;
    private final double maxDurationMillis;
    private final long lastRunLoop;
    private final long nextDueLoop;

    ScheduledTaskStats(String name, TaskKind kind, int periodLoops,
                       int phase, int priority, boolean enabled,
                       boolean oneShot, long runCount,
                       long deferredCount, long failureCount,
                       double lastDurationMillis,
                       double meanDurationMillis,
                       double maxDurationMillis, long lastRunLoop,
                       long nextDueLoop) {
        this.name = name;
        this.kind = kind;
        this.periodLoops = periodLoops;
        this.phase = phase;
        this.priority = priority;
        this.enabled = enabled;
        this.oneShot = oneShot;
        this.runCount = runCount;
        this.deferredCount = deferredCount;
        this.failureCount = failureCount;
        this.lastDurationMillis = lastDurationMillis;
        this.meanDurationMillis = meanDurationMillis;
        this.maxDurationMillis = maxDurationMillis;
        this.lastRunLoop = lastRunLoop;
        this.nextDueLoop = nextDueLoop;
    }

    public String getName() { return name; }
    public TaskKind getKind() { return kind; }
    /** Run every this many loops (1 = every loop). */
    public int getPeriodLoops() { return periodLoops; }
    /** Loop offset within the period this task is due on. */
    public int getPhase() { return phase; }
    /** Higher runs earlier when several tasks are due. */
    public int getPriority() { return priority; }
    public boolean isEnabled() { return enabled; }
    public boolean isOneShot() { return oneShot; }
    public long getRunCount() { return runCount; }
    /** Loops this task was due but pushed to a later loop. */
    public long getDeferredCount() { return deferredCount; }
    /** Times the task body threw (isolated; scheduler kept going). */
    public long getFailureCount() { return failureCount; }
    public double getLastDurationMillis() { return lastDurationMillis; }
    public double getMeanDurationMillis() { return meanDurationMillis; }
    public double getMaxDurationMillis() { return maxDurationMillis; }
    /** Loop index of the last run, -1 if never. */
    public long getLastRunLoop() { return lastRunLoop; }
    /** Loop index this task is next due. */
    public long getNextDueLoop() { return nextDueLoop; }

    public String line() {
        return String.format(Locale.ROOT,
                "%s %s every %d loop(s) phase %d prio %d%s runs %d deferred %d failures %d mean %.2fms max %.2fms",
                name, kind, periodLoops, phase, priority,
                enabled ? "" : " DISABLED", runCount, deferredCount,
                failureCount, meanDurationMillis, maxDurationMillis);
    }

    @Override public String toString() { return line(); }
}
