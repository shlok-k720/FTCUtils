package com.rmsftc.utils.ftc.daemons

import com.rmsftc.utils.Clock as CoreClock
import com.rmsftc.utils.math.units.NumericalValue
import com.rmsftc.utils.math.units.basic.TimeUnit
import java.util.Objects

/**
 * The exemplar daemon: snapshots time on the daemon thread so any code can
 * read "now" and "dt" without threading a clock through every class.
 * [Daemons] ticks [instance] first on every tick, registered or not.
 *
 * ```java
 * Daemons.start();
 * // anywhere:
 * double now = Clock.getInstance().nowSeconds();
 * double dt = Clock.getInstance().dtSeconds();
 * ```
 * ```kotlin
 * Daemons.start()
 * val now = Clock.instance.nowSeconds()
 * ```
 *
 * **dt here is the daemon tick interval, NOT the OpMode loop dt.** With the
 * default 5 ms daemon period, [dtSeconds] is about 0.005 no matter how fast
 * or slow your OpMode loop runs. Do not feed it to controllers or limiters
 * that expect loop dt; measure that in the loop (core `Clock.Helper`).
 *
 * Reads are snapshots from the last daemon tick, not live clock reads: if
 * daemons are not running, [nowSeconds] is frozen at the last tick (or 0
 * before the first). [ageSeconds] / [isStale] tell you how old the snapshot
 * is. Swap the time source (e.g. a fake clock in tests) with
 * [setInstance]`(Clock(fakeClock))`; [resetInstance] restores the system
 * clock. This is bookkeeping only — it touches no hardware.
 */
class Clock @JvmOverloads constructor(
    /** The underlying time source (core clock). */
    val source: CoreClock = CoreClock.instance,
) : Daemon {

    /** Immutable snapshot, swapped atomically per tick. */
    private class Snapshot(
        val nowNanos: Long,
        val dtNanos: Long,
        val tickCount: Long,
        val sessionId: Long,
        val ticked: Boolean,
    )

    @Volatile
    private var snapshot = Snapshot(0L, 0L, 0L, -1L, false)

    override fun tick(context: DaemonContext) {
        val now = source.nowNanos()
        val previous = snapshot
        // First tick ever, first tick of a session, or after reset(): dt 0,
        // never a giant gap from before the session started.
        val dt = if (!previous.ticked || previous.sessionId != context.sessionId) {
            0L
        } else {
            now - previous.nowNanos
        }
        snapshot = Snapshot(now, dt, previous.tickCount + 1, context.sessionId, true)
    }

    override fun priority(): Int = Int.MIN_VALUE

    override fun name(): String = "Clock"

    /** Time snapshot from the last daemon tick, in seconds (0 before the first tick). */
    fun nowSeconds(): Double = snapshot.nowNanos / 1e9

    /** Time snapshot from the last daemon tick. */
    fun now(): NumericalValue<TimeUnit> =
        NumericalValue(snapshot.nowNanos.toDouble(), TimeUnit.NANOSECOND)

    /**
     * Seconds between the last two daemon ticks — the **daemon tick
     * interval** (about 0.005 at the default period), **not** OpMode loop
     * dt. Zero on the first tick of a session.
     */
    fun dtSeconds(): Double = snapshot.dtNanos / 1e9

    /** Time between the last two daemon ticks. See [dtSeconds] — daemon interval, not loop dt. */
    fun dt(): NumericalValue<TimeUnit> =
        NumericalValue(snapshot.dtNanos.toDouble(), TimeUnit.NANOSECOND)

    /**
     * How old the snapshot is, in seconds: live source time minus the last
     * tick's snapshot. Infinite before the first tick. Grows without bound
     * while daemons are stopped.
     */
    fun ageSeconds(): Double {
        val current = snapshot
        if (!current.ticked) return Double.POSITIVE_INFINITY
        return (source.nowNanos() - current.nowNanos) / 1e9
    }

    /** Whether the snapshot is older than [maxAgeSeconds] (or was never taken). */
    fun isStale(maxAgeSeconds: Double): Boolean = ageSeconds() > maxAgeSeconds

    /** Whether the snapshot is older than 100 ms (or was never taken). */
    fun isStale(): Boolean = isStale(DEFAULT_STALE_SECONDS)

    /** Daemon ticks this clock has taken since construction/[reset]. */
    fun tickCount(): Long = snapshot.tickCount

    /** Forgets the snapshot; the next tick reports dt 0. */
    fun reset() {
        snapshot = Snapshot(0L, 0L, 0L, -1L, false)
    }

    companion object {
        /** Default staleness bound for [isStale]: 100 ms. */
        const val DEFAULT_STALE_SECONDS: Double = 0.1

        /**
         * The shared clock [Daemons] ticks first. Java:
         * `Clock.getInstance()` / `Clock.setInstance(...)`; Kotlin:
         * `Clock.instance`.
         */
        @JvmStatic
        @Volatile
        var instance: Clock = Clock()
            set(value) {
                field = Objects.requireNonNull(value, "instance")
            }

        /** Restores [instance] to a fresh system-clock [Clock]. */
        @JvmStatic
        fun resetInstance() {
            instance = Clock()
        }
    }
}
