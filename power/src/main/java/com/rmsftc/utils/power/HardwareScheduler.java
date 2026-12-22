package com.rmsftc.utils.power;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.logger.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Staggers hardware reads and writes across loops so no single loop
 * pays for every sensor and servo at once — the classic cause of
 * 5 ms loops with a 30 ms spike every time everything lines up.
 *
 * <pre>
 * HardwareScheduler scheduler = new HardwareScheduler();
 * scheduler.read("bulk-read", 1, () -&gt; hub.bulkRead());       // every loop
 * scheduler.read("imu", 2, () -&gt; imu.update());                // every 2nd loop
 * scheduler.read("color", 5, () -&gt; color.update());            // every 5th
 * scheduler.write("servos", 2, () -&gt; servos.write());          // phase auto-staggered
 * scheduler.setMaxTasksPerLoop(4);                              // cap the spike
 *
 * // in the loop, once:
 * scheduler.runDue();
 * </pre>
 *
 * <p>Each task has a period (every N loops) and a phase (which loop
 * within the period). Phases are auto-assigned to spread tasks with
 * the same period across different loops unless you pass one
 * explicitly. When several tasks are due in one loop they run
 * highest-priority first, reads before writes at equal priority,
 * most-overdue first after that.
 *
 * <p>Two caps keep a loop bounded: {@code maxTasksPerLoop} and a
 * time budget ({@code setTimeBudgetMillis}; checked before each
 * task after the first, so at least one due task always runs and
 * the schedule cannot starve). Tasks pushed past a cap are
 * <em>deferred</em> to the next loop — they stay due and, being
 * overdue, sort earlier next time. Missed periods coalesce: a task
 * deferred for three periods runs once, not three times.
 *
 * <p>Task bodies run on the calling thread (the OpMode loop). A
 * throwing body is caught, counted, logged, and never stops the
 * remaining tasks or the loop. One-shot delayed tasks
 * ({@link #oneShot}) cover "write this servo in 3 loops".
 *
 * <p>Not a thread pool and not for blocking work: bodies should be
 * the hardware call itself. Thread-safe for registration/stats;
 * {@code runDue} is meant to be called from one loop thread.
 */
public final class HardwareScheduler {

    private static final class Task {
        final String name;
        final TaskKind kind;
        final int periodLoops;
        final int phase;
        final int priority;
        final Runnable body;
        final boolean oneShot;
        boolean enabled = true;
        long nextDueLoop;
        long runCount;
        long deferredCount;
        long failureCount;
        long totalDurationNanos;
        long maxDurationNanos;
        long lastDurationNanos;
        long lastRunLoop = -1;

        Task(String name, TaskKind kind, int periodLoops, int phase,
             int priority, Runnable body, boolean oneShot,
             long nextDueLoop) {
            this.name = name;
            this.kind = kind;
            this.periodLoops = periodLoops;
            this.phase = phase;
            this.priority = priority;
            this.body = body;
            this.oneShot = oneShot;
            this.nextDueLoop = nextDueLoop;
        }

        ScheduledTaskStats snapshot() {
            return new ScheduledTaskStats(name, kind, periodLoops, phase,
                    priority, enabled, oneShot, runCount, deferredCount,
                    failureCount, lastDurationNanos / 1e6,
                    runCount == 0 ? 0
                            : totalDurationNanos / 1e6 / runCount,
                    maxDurationNanos / 1e6, lastRunLoop, nextDueLoop);
        }
    }

    private final Clock clock;
    private final Map<String, Task> tasks = new LinkedHashMap<>();
    private long loopIndex;
    private int maxTasksPerLoop;
    private double timeBudgetMillis;
    private ScheduleResult lastResult = ScheduleResult.empty(-1);
    private long totalRuns;
    private long totalDeferred;
    private long totalFailures;

    public HardwareScheduler() {
        this(null);
    }

    /** {@code clock == null} uses the shared core clock. */
    public HardwareScheduler(Clock clock) {
        this.clock = clock;
    }

    // ---- registration ------------------------------------------------

    /**
     * Registers a repeating task. Phase is auto-staggered: tasks
     * sharing a period are spread across its loops.
     */
    public HardwareScheduler register(String name, TaskKind kind,
                                      int periodLoops, Runnable body) {
        return register(name, kind, periodLoops, -1, 0, body);
    }

    /**
     * Full form. {@code phase < 0} auto-staggers; otherwise the task
     * is due on loops where {@code loop % periodLoops == phase}
     * (phase is taken modulo the period). Higher {@code priority}
     * runs earlier among due tasks.
     */
    public synchronized HardwareScheduler register(
            String name, TaskKind kind, int periodLoops, int phase,
            int priority, Runnable body) {
        requireName(name);
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(body, "body");
        if (periodLoops < 1) {
            throw new IllegalArgumentException("periodLoops must be >= 1");
        }
        if (tasks.containsKey(name)) {
            throw new IllegalArgumentException(
                    "task already registered: " + name);
        }
        int resolvedPhase = phase < 0
                ? autoPhase(periodLoops)
                : Math.floorMod(phase, periodLoops);
        long firstDue = firstDueLoop(resolvedPhase, periodLoops);
        tasks.put(name, new Task(name, kind, periodLoops, resolvedPhase,
                priority, body, false, firstDue));
        return this;
    }

    /** A {@link TaskKind#READ} task every loop. */
    public HardwareScheduler read(String name, Runnable body) {
        return read(name, 1, body);
    }

    /** A {@link TaskKind#READ} task every {@code periodLoops} loops. */
    public HardwareScheduler read(String name, int periodLoops,
                                  Runnable body) {
        return register(name, TaskKind.READ, periodLoops, body);
    }

    /** A {@link TaskKind#WRITE} task every loop. */
    public HardwareScheduler write(String name, Runnable body) {
        return write(name, 1, body);
    }

    /** A {@link TaskKind#WRITE} task every {@code periodLoops} loops. */
    public HardwareScheduler write(String name, int periodLoops,
                                   Runnable body) {
        return register(name, TaskKind.WRITE, periodLoops, body);
    }

    /** An {@link TaskKind#OTHER} task every loop. */
    public HardwareScheduler task(String name, Runnable body) {
        return task(name, 1, body);
    }

    /** An {@link TaskKind#OTHER} task every {@code periodLoops} loops. */
    public HardwareScheduler task(String name, int periodLoops,
                                  Runnable body) {
        return register(name, TaskKind.OTHER, periodLoops, body);
    }

    /**
     * Registers several same-period tasks with phases spread evenly
     * across the period — the explicit form of auto-staggering.
     * Names and bodies pair up by index.
     */
    public synchronized HardwareScheduler registerStaggered(
            TaskKind kind, int periodLoops, List<String> names,
            List<? extends Runnable> bodies) {
        Objects.requireNonNull(names, "names");
        Objects.requireNonNull(bodies, "bodies");
        if (names.size() != bodies.size()) {
            throw new IllegalArgumentException(
                    "names and bodies must have the same size");
        }
        for (int i = 0; i < names.size(); i++) {
            int phase = names.size() == 1 ? 0
                    : (int) Math.round((double) i * periodLoops
                            / names.size()) % periodLoops;
            register(names.get(i), kind, periodLoops, phase, 0,
                    bodies.get(i));
        }
        return this;
    }

    /**
     * Runs {@code body} once, {@code delayLoops} loops from now
     * (0 = next {@link #runDue()}), then removes itself. Reusing a
     * live task's name throws; the name frees up after it runs.
     */
    public synchronized HardwareScheduler oneShot(
            String name, TaskKind kind, int delayLoops, Runnable body) {
        requireName(name);
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(body, "body");
        if (delayLoops < 0) {
            throw new IllegalArgumentException("delayLoops must be >= 0");
        }
        if (tasks.containsKey(name)) {
            throw new IllegalArgumentException(
                    "task already registered: " + name);
        }
        tasks.put(name, new Task(name, kind, 1, 0, 0, body, true,
                loopIndex + delayLoops));
        return this;
    }

    /** One-shot {@link TaskKind#OTHER} task; see {@link #oneShot}. */
    public HardwareScheduler oneShot(String name, int delayLoops,
                                     Runnable body) {
        return oneShot(name, TaskKind.OTHER, delayLoops, body);
    }

    private int autoPhase(int periodLoops) {
        if (periodLoops == 1) {
            return 0;
        }
        boolean[] used = new boolean[periodLoops];
        int samePeriod = 0;
        for (Task t : tasks.values()) {
            if (!t.oneShot && t.periodLoops == periodLoops) {
                used[t.phase] = true;
                samePeriod++;
            }
        }
        for (int i = 0; i < periodLoops; i++) {
            int candidate = (samePeriod + i) % periodLoops;
            if (!used[candidate]) {
                return candidate;
            }
        }
        return samePeriod % periodLoops;
    }

    private long firstDueLoop(int phase, int periodLoops) {
        long loop = loopIndex;
        while (Math.floorMod(loop, periodLoops) != phase) {
            loop++;
        }
        return loop;
    }

    public synchronized boolean unregister(String name) {
        return tasks.remove(name) != null;
    }

    public synchronized boolean isRegistered(String name) {
        return tasks.containsKey(name);
    }

    /** Disabled tasks never run and do not accumulate deferrals. */
    public synchronized boolean setEnabled(String name, boolean enabled) {
        Task task = tasks.get(name);
        if (task == null) {
            return false;
        }
        task.enabled = enabled;
        if (enabled && !task.oneShot && task.nextDueLoop < loopIndex) {
            // Rejoin the schedule at the next phase slot instead of
            // firing immediately for every missed period.
            task.nextDueLoop = firstDueLoop(task.phase, task.periodLoops);
        }
        return true;
    }

    public synchronized boolean isEnabled(String name) {
        Task task = tasks.get(name);
        return task != null && task.enabled;
    }

    // ---- caps ----------------------------------------------------------

    /** Max tasks run per loop; 0 (default) = no cap. */
    public synchronized void setMaxTasksPerLoop(int maxTasksPerLoop) {
        if (maxTasksPerLoop < 0) {
            throw new IllegalArgumentException(
                    "maxTasksPerLoop must be >= 0");
        }
        this.maxTasksPerLoop = maxTasksPerLoop;
    }

    public synchronized int getMaxTasksPerLoop() { return maxTasksPerLoop; }

    /** Chainable {@link #setMaxTasksPerLoop}. */
    public HardwareScheduler withMaxTasksPerLoop(int maxTasksPerLoop) {
        setMaxTasksPerLoop(maxTasksPerLoop);
        return this;
    }

    /**
     * Time budget for one {@link #runDue()} in milliseconds;
     * 0 (default) = no budget. Checked before each task after the
     * first, so one due task always runs.
     */
    public synchronized void setTimeBudgetMillis(double millis) {
        if (!(millis >= 0) || !Double.isFinite(millis)) {
            throw new IllegalArgumentException(
                    "timeBudgetMillis must be >= 0");
        }
        this.timeBudgetMillis = millis;
    }

    public synchronized double getTimeBudgetMillis() {
        return timeBudgetMillis;
    }

    /** Chainable {@link #setTimeBudgetMillis}. */
    public HardwareScheduler withTimeBudgetMillis(double millis) {
        setTimeBudgetMillis(millis);
        return this;
    }

    // ---- running -------------------------------------------------------

    /**
     * Runs every task due this loop (subject to the caps), then
     * advances the loop counter. Call exactly once per loop
     * iteration.
     */
    public ScheduleResult runDue() {
        List<Task> due = new ArrayList<>();
        long loop;
        int cap;
        double budgetMillis;
        synchronized (this) {
            loop = loopIndex;
            cap = maxTasksPerLoop;
            budgetMillis = timeBudgetMillis;
            for (Task task : tasks.values()) {
                if (task.enabled && task.nextDueLoop <= loop) {
                    due.add(task);
                }
            }
            Collections.sort(due, new Comparator<Task>() {
                @Override public int compare(Task a, Task b) {
                    if (a.priority != b.priority) {
                        return Integer.compare(b.priority, a.priority);
                    }
                    int kindOrder = Integer.compare(
                            a.kind.ordinal(), b.kind.ordinal());
                    if (kindOrder != 0) {
                        return kindOrder;
                    }
                    // Most overdue first, so deferrals self-correct.
                    return Long.compare(a.nextDueLoop, b.nextDueLoop);
                }
            });
        }

        long startNanos = nowNanos();
        List<String> ran = new ArrayList<>();
        List<String> deferred = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (Task task : due) {
            boolean overCap = cap > 0 && ran.size() >= cap;
            boolean overBudget = budgetMillis > 0 && !ran.isEmpty()
                    && (nowNanos() - startNanos) / 1e6 >= budgetMillis;
            if (overCap || overBudget) {
                deferred.add(task.name);
                synchronized (this) {
                    task.deferredCount++;
                    totalDeferred++;
                }
                continue;
            }
            long taskStart = nowNanos();
            boolean ok = true;
            try {
                task.body.run();
            } catch (Throwable t) {
                ok = false;
                Logger.error("HardwareScheduler",
                        "task '" + task.name + "' threw", t);
            }
            long duration = Math.max(0, nowNanos() - taskStart);
            ran.add(task.name);
            if (!ok) {
                failed.add(task.name);
            }
            synchronized (this) {
                task.runCount++;
                task.lastRunLoop = loop;
                task.lastDurationNanos = duration;
                task.totalDurationNanos += duration;
                task.maxDurationNanos = Math.max(
                        task.maxDurationNanos, duration);
                totalRuns++;
                if (!ok) {
                    task.failureCount++;
                    totalFailures++;
                }
                if (task.oneShot) {
                    tasks.remove(task.name);
                } else {
                    // Next phase slot strictly after this loop;
                    // missed periods coalesce into this one run.
                    long next = task.nextDueLoop + task.periodLoops;
                    while (next <= loop) {
                        next += task.periodLoops;
                    }
                    task.nextDueLoop = next;
                }
            }
        }

        ScheduleResult result = new ScheduleResult(loop, ran, deferred,
                failed, (nowNanos() - startNanos) / 1e6);
        synchronized (this) {
            loopIndex = loop + 1;
            lastResult = result;
        }
        return result;
    }

    // ---- introspection ---------------------------------------------------

    /** Next loop index {@link #runDue()} will process. */
    public synchronized long getLoopIndex() { return loopIndex; }
    public synchronized ScheduleResult getLastResult() { return lastResult; }
    public synchronized int size() { return tasks.size(); }
    public synchronized long getTotalRuns() { return totalRuns; }
    public synchronized long getTotalDeferred() { return totalDeferred; }
    public synchronized long getTotalFailures() { return totalFailures; }

    /** Snapshot of every task, registration order. */
    public synchronized List<ScheduledTaskStats> snapshot() {
        List<ScheduledTaskStats> out = new ArrayList<>();
        for (Task task : tasks.values()) {
            out.add(task.snapshot());
        }
        return out;
    }

    /** Snapshot of one task, or {@code null} if not registered. */
    public synchronized ScheduledTaskStats getTask(String name) {
        Task task = tasks.get(name);
        return task == null ? null : task.snapshot();
    }

    /** Names of enabled tasks due on the next {@link #runDue()}. */
    public synchronized List<String> dueNextLoop() {
        List<String> out = new ArrayList<>();
        for (Task task : tasks.values()) {
            if (task.enabled && task.nextDueLoop <= loopIndex) {
                out.add(task.name);
            }
        }
        return out;
    }

    /** One telemetry line. */
    public synchronized String summary() {
        return String.format(Locale.ROOT,
                "Scheduler %d task(s) loop %d runs %d deferred %d failures %d last ran %s",
                tasks.size(), loopIndex, totalRuns, totalDeferred,
                totalFailures, lastResult.getRan());
    }

    /**
     * Clears statistics and restarts the loop counter at 0.
     * Registrations and caps stay; schedules re-phase from loop 0.
     * Pending one-shots are dropped.
     */
    public synchronized void reset() {
        loopIndex = 0;
        totalRuns = 0;
        totalDeferred = 0;
        totalFailures = 0;
        lastResult = ScheduleResult.empty(-1);
        List<String> drop = new ArrayList<>();
        for (Task task : tasks.values()) {
            if (task.oneShot) {
                drop.add(task.name);
                continue;
            }
            task.runCount = 0;
            task.deferredCount = 0;
            task.failureCount = 0;
            task.totalDurationNanos = 0;
            task.maxDurationNanos = 0;
            task.lastDurationNanos = 0;
            task.lastRunLoop = -1;
            task.nextDueLoop = firstDueLoop(task.phase, task.periodLoops);
        }
        for (String name : drop) {
            tasks.remove(name);
        }
    }

    private long nowNanos() {
        Clock c = clock != null ? clock : Clock.getInstance();
        return c.nowNanos();
    }

    private static void requireName(String name) {
        Objects.requireNonNull(name, "name");
        if (name.trim().isEmpty()) {
            throw new IllegalArgumentException("name must not be blank");
        }
    }
}
