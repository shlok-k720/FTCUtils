package com.rmsftc.utils.test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FakeClockTest {
    @Test
    void timeOnlyMovesWhenTheTestMovesIt() {
        FakeClock clock = new FakeClock();
        assertEquals(0L, clock.nowNanos());
        clock.add(1_500_000_000L);
        assertEquals(1_500_000_000L, clock.nowNanos());
        assertEquals(1.5, clock.nowSeconds(), 1e-12);
        clock.set(42L);
        assertEquals(42L, clock.nowNanos());
    }
}
