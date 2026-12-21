package com.rmsftc.utils

import com.rmsftc.utils.math.units.NumericalValue
import com.rmsftc.utils.math.units.basic.TimeUnit
import java.util.function.Supplier

/**
 * Any supplier of time, as a unit-tagged [NumericalValue]. The shared
 * [instance] clock defaults to the system clock ([System.nanoTime]
 * in nanoseconds); swap it by assigning it (e.g. a fake clock in
 * tests). Read `Clock.instance` everywhere so the swap takes effect. For plain nanosecond longs, use [nowNanos] or
 * [asLongSupplier].
 */
fun interface Clock : Supplier<NumericalValue<TimeUnit>> {

    /** The current time, in whatever unit this clock reports. */
    fun now(): NumericalValue<TimeUnit> = get()

    /** The current time in nanoseconds. */
    fun nowNanos(): Long =
        get().convertTo(TimeUnit.NANOSECOND).value.toLong()

    /** The current time in seconds. */
    fun nowSeconds(): Double =
        get().convertTo(TimeUnit.SECOND).value

    /** This clock as a plain nanosecond [Supplier]. */
    fun asLongSupplier(): Supplier<Long> = Supplier { nowNanos() }

    /**
     * Tracks the time between [update] calls: call it once per loop
     * and read [dt] (or the seconds/nanos shortcuts). The first update
     * reports a dt of zero.
     */
    class Helper(private val clock: Clock) {
        private var last: NumericalValue<TimeUnit>? = null
        private var dt: NumericalValue<TimeUnit> =
            NumericalValue(0.0, TimeUnit.NANOSECOND)

        fun update() {
            val now = clock.get()
            val previous = last
            dt = if (previous == null) {
                NumericalValue(0.0, now.unit)
            } else {
                now.subtract(previous)
            }
            last = now
        }

        /** Time since the previous [update] (zero on the first). */
        fun dt(): NumericalValue<TimeUnit> = dt

        fun dtSeconds(): Double = dt.convertTo(TimeUnit.SECOND).value

        fun dtNanos(): Long =
            dt.convertTo(TimeUnit.NANOSECOND).value.toLong()
    }

    companion object {
        /** A fresh system clock: [System.nanoTime] in nanoseconds. */
        @JvmStatic
        fun system(): Clock = Clock {
            NumericalValue(System.nanoTime().toDouble(), TimeUnit.NANOSECOND)
        }

        /**
         * The shared clock. Assigning (`Clock.instance = mine` in
         * Kotlin, [setInstance] in Java) replaces it everywhere
         * `Clock.instance` is read. Install before building anything
         * that captures it.
         */
        @JvmStatic
        @Volatile
        var instance: Clock = system()
            @JvmName("getInstance") get
            @JvmName("setInstance") set
    }
}
