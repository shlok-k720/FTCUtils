package com.rmsftc.utils.ftc.daemons;

/**
 * A unit of background bookkeeping, ticked by {@link Daemons} on its single
 * background thread at a fixed rate (5 ms by default).
 *
 * <p><b>Use daemons for bookkeeping only</b> — snapshotting time (see
 * {@link Clock}), expiring caches, aggregating statistics, watching a value
 * and recording that it changed. <b>Never touch hardware or robot systems
 * from a daemon</b>: no motor/servo writes, no sensor reads that assume
 * OpMode-loop timing, no driving state machines that move the robot. The
 * daemon thread is not the OpMode loop; hardware commands belong in the
 * loop, where stop behavior and timing are under the OpMode's control.
 * The daemon system itself never touches {@code opModeIsActive()} or any
 * other OpMode state.
 *
 * <p>Register with {@link Daemons#register(Daemon)} (registering the same
 * instance twice is a no-op), or use the lambda forms
 * {@link Daemons#register(String, java.util.function.Consumer)}. Lower
 * {@link #priority()} runs earlier within a tick; {@link Clock} always
 * ticks first regardless.
 */
public interface Daemon {
    /**
     * Called once per daemon tick on the daemon thread. Keep it short and
     * non-blocking: a slow daemon delays every daemon after it and stretches
     * the tick interval. Throwing is caught by the manager; a daemon that
     * throws on 5 consecutive ticks is disabled for the rest of the session.
     */
    default void tick(DaemonContext context) {
        // Legacy bridge: pre-redesign daemons implemented execute().
        execute();
    }

    /**
     * The pre-redesign daemon method.
     *
     * @deprecated Implement {@link #tick(DaemonContext)} instead. This
     * remains only so old implementations still compile and run; the
     * manager calls {@code tick}, whose default delegates here.
     */
    @Deprecated
    default void execute() {
    }

    /** Called on the thread that starts the session, before the first tick. */
    default void onStart() {
    }

    /** Called after the daemon thread has stopped for the session. */
    default void onStop() {
    }

    /** Tick order within a session: lower runs earlier. Default 0. */
    default int priority() {
        return 0;
    }

    /** Human-readable name for logs. Default: the class's simple name. */
    default String name() {
        String simple = getClass().getSimpleName();
        return simple.isEmpty() ? getClass().getName() : simple;
    }
}
