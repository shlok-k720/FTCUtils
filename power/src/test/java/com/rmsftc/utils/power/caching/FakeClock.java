package com.rmsftc.utils.power.caching;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.TimeUnit;

/** A core {@link Clock} that only moves when the test moves it. */
final class FakeClock implements Clock {
    private long nanos = 1_000_000_000L;

    @Override
    public NumericalValue<TimeUnit> get() {
        return new NumericalValue<>((double) nanos, TimeUnit.NANOSECOND);
    }

    long nanos() {
        return nanos;
    }

    void advanceSeconds(double seconds) {
        nanos += (long) (seconds * 1_000_000_000L);
    }

    void advanceMillis(double millis) {
        nanos += (long) (millis * 1_000_000L);
    }
}
