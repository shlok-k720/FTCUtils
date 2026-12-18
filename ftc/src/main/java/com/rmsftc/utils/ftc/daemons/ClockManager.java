package com.rmsftc.utils.ftc.daemons;

import com.rmsftc.utils.logger.Logger;
import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.TimeUnit;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The old static-clock daemon holder.
 *
 * @deprecated Use {@link Clock} via {@link Clock#getInstance()} (Kotlin:
 * {@code Clock.instance}), ticked by {@link Daemons#start()}. Every method
 * here delegates to that instance. Note the semantics change: time now
 * snapshots on the daemon thread at the daemon period (5 ms default), so
 * {@link #getDtSeconds()} is the daemon tick interval, not OpMode loop dt.
 */
@Deprecated
public class ClockManager {
    private static final AtomicBoolean WARNED_MANUAL_TICK = new AtomicBoolean();

    /** The time source behind {@link Clock#getInstance()}. */
    public static com.rmsftc.utils.Clock getClock() {
        return Clock.getInstance().getSource();
    }

    /** Swaps the shared clock's time source (e.g. a fake clock in tests). */
    public static void setClock(com.rmsftc.utils.Clock clock) {
        Clock.setInstance(new Clock(Objects.requireNonNull(clock, "clock")));
        Logger.debug("com.rmsftc.utils: ClockManager", "clock source swapped");
    }

    /**
     * The old per-loop daemon method. Guarded no-op while {@link Daemons}
     * is running (the daemon thread ticks the clock; a manual call would
     * double-tick). When daemons are stopped it ticks the clock once, for
     * legacy manual loops.
     */
    public static void daemon() {
        if (Daemons.isRunning()) {
            if (WARNED_MANUAL_TICK.compareAndSet(false, true)) {
                Logger.warn("com.rmsftc.utils: ClockManager",
                        "ClockManager.daemon() called while Daemons is running; ignored "
                                + "(the daemon thread ticks Clock; manual calls would double-tick)");
            }
            return;
        }
        Clock.getInstance().tick(new DaemonContext(
                Clock.getInstance().tickCount(), 0L, 0.0, System.nanoTime()));
    }

    /** The time snapshot from the most recent daemon tick. */
    public static NumericalValue<TimeUnit> getTime() {
        return Clock.getInstance().now();
    }

    /** Time between the last two daemon ticks (daemon interval, not loop dt). */
    public static NumericalValue<TimeUnit> getDt() {
        return Clock.getInstance().dt();
    }

    public static double getDtSeconds() {
        return Clock.getInstance().dtSeconds();
    }

    public static double getTimeSeconds() {
        return Clock.getInstance().nowSeconds();
    }

    /** Forgets the previous snapshot; the next daemon tick reports dt = 0. */
    public static void reset() {
        Clock.getInstance().reset();
    }
}
