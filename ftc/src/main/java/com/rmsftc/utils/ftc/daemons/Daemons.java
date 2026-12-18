package com.rmsftc.utils.ftc.daemons;

import com.rmsftc.utils.logger.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/**
 * Owns the one background thread that ticks registered {@link Daemon}s.
 *
 * <p>This replaces the old design, in which {@code @FTCDaemon} methods were
 * collected by a scanner but nothing in the library ever called them —
 * consumers iterated the registry by hand in their OpMode loop, which
 * double-ticked as soon as anything else also iterated it. Now registration
 * is explicit, ticking has exactly one owner (this manager's thread), and
 * manual iteration is a guarded no-op (see the deprecated
 * {@code DaemonManager} shim).
 *
 * <pre>
 * Daemons.register("watchdog", ctx -&gt; { ... bookkeeping only ... });
 * // in OpMode init/start:
 * Daemons.start();          // 5 ms period; Clock ticks first, always
 * // in OpMode stop (or rely on the PostStop/Destroy force-stop hooks):
 * Daemons.stop();
 * // or scoped:
 * try (AutoCloseable session = Daemons.startSession()) { ... }
 * </pre>
 *
 * <p><b>Use:</b> bookkeeping that should happen whether or not the OpMode
 * loop is turning — time snapshots ({@link Clock}), cache expiry,
 * statistics, change recording. <b>Do not use</b> for hardware or robot
 * systems: no motor/servo writes, no mechanism state machines, nothing
 * whose timing or stop behavior must match the OpMode loop. The daemon
 * system never touches {@code opModeIsActive()} or any OpMode state; it is
 * force-stopped on OpMode PostStop and on app Destroy (wired in
 * {@code Hooks}) so a forgotten {@link #stop()} cannot leak the thread
 * across OpModes, but explicit start/stop in your OpMode is still the
 * intended pattern.
 *
 * <p>Semantics:
 * <ul>
 *   <li>Registration is deduplicated by identity: registering the same
 *       instance (or the same lambda object) twice registers it once.
 *       Registrations persist across start/stop sessions until
 *       {@link #unregister(Daemon)}.</li>
 *   <li>{@link Clock#getInstance()} ticks first on every tick, whether or
 *       not it was registered; registering it yourself is harmless and
 *       never double-ticks it.</li>
 *   <li>Fixed-rate schedule: ticks are scheduled every period; if a tick
 *       overruns, missed slots are skipped rather than burst-caught-up.</li>
 *   <li>A daemon that throws is caught and logged; after
 *       {@value #MAX_CONSECUTIVE_FAILURES} consecutive failures it is
 *       disabled for the rest of the session (other daemons keep ticking).
 *       Failures reset on the next {@link #start()}.</li>
 *   <li>Start/stop are CAS-guarded and generation-tokened: a thread from a
 *       previous session can never tick into a later one, even across a
 *       fast stop/start.</li>
 * </ul>
 */
public final class Daemons {
    /** Default tick period: 5 ms. */
    public static final long DEFAULT_PERIOD_MILLIS = 5L;
    /** Consecutive tick failures before a daemon is disabled for the session. */
    public static final int MAX_CONSECUTIVE_FAILURES = 5;

    private static final String TAG = "com.rmsftc.utils: Daemons";

    private enum State { STOPPED, RUNNING }

    private static final class Entry {
        final Object key;      // identity-dedup key (daemon or lambda object)
        final Daemon daemon;
        int consecutiveFailures;
        boolean disabled;

        Entry(Object key, Daemon daemon) {
            this.key = key;
            this.daemon = daemon;
        }
    }

    // Copy-on-write: registration can happen from any thread (including a
    // daemon tick) without locking the tick loop.
    private static final CopyOnWriteArrayList<Entry> ENTRIES = new CopyOnWriteArrayList<>();
    private static final AtomicReference<State> STATE = new AtomicReference<>(State.STOPPED);
    private static final AtomicLong GENERATION = new AtomicLong();
    private static final AtomicLong SESSION_ID = new AtomicLong();
    private static volatile Thread thread;
    private static volatile long periodMillis = DEFAULT_PERIOD_MILLIS;
    private static long tickIndex; // daemon thread / tickOnce only

    private Daemons() {
    }

    // ---- registration ----------------------------------------------------

    /**
     * Registers {@code daemon}. Registering the same instance again is a
     * no-op.
     *
     * @return whether this call added the daemon
     */
    public static boolean register(Daemon daemon) {
        Objects.requireNonNull(daemon, "daemon");
        return registerInternal(daemon, daemon);
    }

    /** Registers a lambda daemon with priority 0. See {@link #register(String, int, Consumer)}. */
    public static Daemon register(String name, Consumer<DaemonContext> tick) {
        return register(name, 0, tick);
    }

    /**
     * Registers a lambda daemon and returns its handle (for
     * {@link #unregister(Daemon)}). Registering the same lambda object
     * again returns the existing handle instead of double-registering.
     */
    public static Daemon register(String name, int priority, Consumer<DaemonContext> tick) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(tick, "tick");
        for (Entry entry : ENTRIES) {
            if (entry.key == tick) {
                return entry.daemon;
            }
        }
        Daemon daemon = new Daemon() {
            @Override public void tick(DaemonContext context) {
                tick.accept(context);
            }
            @Override public int priority() {
                return priority;
            }
            @Override public String name() {
                return name;
            }
        };
        registerInternal(tick, daemon);
        return daemon;
    }

    /** Registers a lambda daemon that does not need the tick context. */
    public static Daemon register(String name, Runnable tick) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(tick, "tick");
        for (Entry entry : ENTRIES) {
            if (entry.key == tick) {
                return entry.daemon;
            }
        }
        Daemon daemon = new Daemon() {
            @Override public void tick(DaemonContext context) {
                tick.run();
            }
            @Override public String name() {
                return name;
            }
        };
        registerInternal(tick, daemon);
        return daemon;
    }

    private static boolean registerInternal(Object key, Daemon daemon) {
        for (Entry entry : ENTRIES) {
            if (entry.key == key || entry.daemon == daemon) {
                return false;
            }
        }
        ENTRIES.add(new Entry(key, daemon));
        return true;
    }

    /** Removes {@code daemon} if registered. @return whether it was registered */
    public static boolean unregister(Daemon daemon) {
        Objects.requireNonNull(daemon, "daemon");
        for (Entry entry : ENTRIES) {
            if (entry.daemon == daemon) {
                return ENTRIES.remove(entry);
            }
        }
        return false;
    }

    /** Snapshot of the currently registered daemons, in registration order. */
    public static List<Daemon> registered() {
        List<Daemon> snapshot = new ArrayList<>();
        for (Entry entry : ENTRIES) {
            snapshot.add(entry.daemon);
        }
        return snapshot;
    }

    // ---- lifecycle ---------------------------------------------------------

    /** Starts ticking at the default {@value #DEFAULT_PERIOD_MILLIS} ms period. */
    public static void start() {
        start(DEFAULT_PERIOD_MILLIS);
    }

    /**
     * Starts the daemon thread ticking every {@code periodMillis}. Starting
     * while already running is a no-op (the running session keeps its
     * period). {@link Clock#getInstance()} ticks first on every tick.
     */
    public static void start(long periodMillis) {
        if (periodMillis <= 0) {
            throw new IllegalArgumentException("periodMillis must be > 0, was " + periodMillis);
        }
        if (!STATE.compareAndSet(State.STOPPED, State.RUNNING)) {
            return;
        }
        Daemons.periodMillis = periodMillis;
        long generation = GENERATION.incrementAndGet();
        long sessionId = SESSION_ID.incrementAndGet();
        tickIndex = 0;
        for (Entry entry : ENTRIES) {
            entry.consecutiveFailures = 0;
            entry.disabled = false;
        }
        Clock clock = Clock.getInstance();
        callOnStart(clock);
        for (Entry entry : orderedEntries()) {
            if (entry.daemon != clock) {
                callOnStart(entry.daemon);
            }
        }
        Thread t = new Thread(() -> runLoop(generation, sessionId, periodMillis),
                "FTCUtils-Daemons");
        t.setDaemon(true);
        thread = t;
        t.start();
        Logger.info(TAG, "daemons started: period=" + periodMillis + "ms, session=" + sessionId
                + ", registered=" + ENTRIES.size());
    }

    /**
     * Starts a session and returns a handle whose {@code close()} stops it.
     * Closing a stale handle (a newer session has since started) does
     * nothing.
     */
    public static AutoCloseable startSession() {
        return startSession(DEFAULT_PERIOD_MILLIS);
    }

    /** {@link #startSession()} with an explicit period. */
    public static AutoCloseable startSession(long periodMillis) {
        start(periodMillis);
        long generation = GENERATION.get();
        AtomicBoolean closed = new AtomicBoolean();
        return () -> {
            if (closed.compareAndSet(false, true) && GENERATION.get() == generation) {
                stop();
            }
        };
    }

    /**
     * Stops the daemon thread and calls {@code onStop} on the clock and
     * every registered daemon. Stopping while already stopped is a no-op.
     * Safe to call from a daemon tick (it will not join itself).
     */
    public static void stop() {
        if (!STATE.compareAndSet(State.RUNNING, State.STOPPED)) {
            return;
        }
        // Invalidate the running thread's generation first: even if it is
        // mid-tick or parked, it can never tick again, and a fast restart
        // gets a fresh generation the zombie cannot match.
        GENERATION.incrementAndGet();
        Thread t = thread;
        thread = null;
        if (t != null && t != Thread.currentThread()) {
            LockSupport.unpark(t);
            t.interrupt();
            try {
                t.join(1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (t.isAlive()) {
                Logger.warn(TAG, "daemon thread did not exit within 1s of stop(); "
                        + "its generation is invalidated so it cannot tick again");
            }
        }
        Clock clock = Clock.getInstance();
        for (Entry entry : orderedEntries()) {
            if (entry.daemon != clock) {
                callOnStop(entry.daemon);
            }
        }
        callOnStop(clock);
        Logger.info(TAG, "daemons stopped");
    }

    public static boolean isRunning() {
        return STATE.get() == State.RUNNING;
    }

    // ---- ticking -----------------------------------------------------------

    private static void runLoop(long generation, long sessionId, long periodMillis) {
        long periodNanos = periodMillis * 1_000_000L;
        long scheduled = System.nanoTime();
        long previousScheduled = 0L;
        while (GENERATION.get() == generation && STATE.get() == State.RUNNING) {
            double dtSeconds = previousScheduled == 0L
                    ? 0.0 : (scheduled - previousScheduled) / 1e9;
            tickAll(new DaemonContext(tickIndex++, sessionId, dtSeconds, scheduled), generation);
            previousScheduled = scheduled;
            scheduled += periodNanos;
            long now = System.nanoTime();
            if (scheduled <= now) {
                // Overran (or parked too long): skip missed slots instead
                // of burst-ticking to catch up.
                scheduled = now + periodNanos;
            }
            long parkNanos = scheduled - System.nanoTime();
            if (parkNanos > 0L) {
                LockSupport.parkNanos(parkNanos);
            }
        }
    }

    private static void tickAll(DaemonContext context, long generation) {
        // Clock first, explicitly, exactly once — registered or not.
        Clock clock = Clock.getInstance();
        tickOne(clock, context);
        for (Entry entry : orderedEntries()) {
            if (entry.daemon == clock || entry.disabled) {
                continue;
            }
            if (generation != 0L && GENERATION.get() != generation) {
                return; // stopped/restarted mid-tick: zombie guard
            }
            tickOne(entry, context);
        }
    }

    private static void tickOne(Daemon daemon, DaemonContext context) {
        try {
            daemon.tick(context);
        } catch (Throwable t) {
            Logger.error(TAG, "daemon '" + safeName(daemon) + "' threw on tick "
                    + context.getTickIndex(), t);
        }
    }

    private static void tickOne(Entry entry, DaemonContext context) {
        try {
            entry.daemon.tick(context);
            entry.consecutiveFailures = 0;
        } catch (Throwable t) {
            entry.consecutiveFailures++;
            Logger.error(TAG, "daemon '" + safeName(entry.daemon) + "' threw on tick "
                    + context.getTickIndex() + " (failure " + entry.consecutiveFailures
                    + "/" + MAX_CONSECUTIVE_FAILURES + ")", t);
            if (entry.consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                entry.disabled = true;
                Logger.error(TAG, "daemon '" + safeName(entry.daemon) + "' disabled for "
                        + "the rest of the session after " + MAX_CONSECUTIVE_FAILURES
                        + " consecutive failures");
            }
        }
    }

    private static List<Entry> orderedEntries() {
        List<Entry> ordered = new ArrayList<>(ENTRIES);
        // Stable sort: priority ascending, registration order breaks ties.
        ordered.sort(Comparator.comparingInt(entry -> entry.daemon.priority()));
        return ordered;
    }

    private static void callOnStart(Daemon daemon) {
        try {
            daemon.onStart();
        } catch (Throwable t) {
            Logger.error(TAG, "daemon '" + safeName(daemon) + "' threw in onStart()", t);
        }
    }

    private static void callOnStop(Daemon daemon) {
        try {
            daemon.onStop();
        } catch (Throwable t) {
            Logger.error(TAG, "daemon '" + safeName(daemon) + "' threw in onStop()", t);
        }
    }

    private static String safeName(Daemon daemon) {
        try {
            return daemon.name();
        } catch (Throwable t) {
            return daemon.getClass().getName();
        }
    }

    /**
     * Test-only single manual tick. Guarded: throws while the background
     * thread is running, because a manual tick alongside it would
     * double-tick every daemon — the exact failure this redesign removes.
     */
    static void tickOnce(double dtSeconds) {
        if (isRunning()) {
            throw new IllegalStateException(
                    "Daemons.tickOnce is test-only and cannot run while the daemon "
                            + "thread is running (that would double-tick)");
        }
        tickAll(new DaemonContext(tickIndex++, SESSION_ID.get(), dtSeconds,
                System.nanoTime()), 0L);
    }

    /** Test-only: forget all registrations (and stop, if running). */
    static void resetForTest() {
        stop();
        ENTRIES.clear();
        tickIndex = 0;
    }
}
