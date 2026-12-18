package com.rmsftc.utils.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PowerCacheTest {
    @Test
    void firstWriteAlwaysHappensAndLastWrittenStartsNaN() {
        PowerCache cache = new PowerCache();
        assertTrue(Double.isNaN(cache.getLastWritten()));
        assertTrue(cache.shouldWrite(0.0));
        assertTrue(cache.shouldWrite(0.5));
        cache.recordWritten(0.5);
        assertEquals(0.5, cache.getLastWritten(), 0.0);
    }

    @Test
    void writesOnlyBeyondEpsilon() {
        PowerCache cache = new PowerCache();
        assertEquals(PowerCache.DEFAULT_EPSILON, cache.getEpsilon(), 0.0);
        cache.recordWritten(0.5);
        assertFalse(cache.shouldWrite(0.5));
        assertFalse(cache.shouldWrite(0.5009));
        assertFalse(cache.shouldWrite(0.4991));
        assertTrue(cache.shouldWrite(0.502));
        assertTrue(cache.shouldWrite(0.498));
        // shouldWrite alone does not move the baseline.
        assertFalse(cache.shouldWrite(0.5009));
        assertEquals(0.5, cache.getLastWritten(), 0.0);
    }

    @Test
    void exactZeroBypassesEpsilonButNotAnExistingZero() {
        PowerCache cache = new PowerCache();
        cache.recordWritten(0.0005);
        assertTrue(cache.shouldWrite(0.0));
        assertTrue(cache.shouldWrite(-0.0));
        cache.recordWritten(0.0);
        assertFalse(cache.shouldWrite(0.0));
        // Leaving zero still obeys epsilon.
        assertFalse(cache.shouldWrite(0.0005));
        assertTrue(cache.shouldWrite(0.002));
    }

    @Test
    void nonFiniteNeverWritesAndHoldsLast() {
        PowerCache cache = new PowerCache();
        assertFalse(cache.shouldWrite(Double.NaN));
        assertFalse(cache.shouldWrite(Double.POSITIVE_INFINITY));
        assertFalse(cache.shouldWrite(Double.NEGATIVE_INFINITY));
        assertTrue(Double.isNaN(cache.getLastWritten()));
        cache.recordWritten(0.25);
        cache.recordWritten(Double.NaN);
        cache.recordWritten(Double.POSITIVE_INFINITY);
        assertEquals(0.25, cache.getLastWritten(), 0.0);
        assertFalse(cache.shouldWrite(Double.NaN));
    }

    @Test
    void invalidateForcesNextWrite() {
        PowerCache cache = new PowerCache();
        cache.recordWritten(0.5);
        assertFalse(cache.shouldWrite(0.5));
        cache.invalidate();
        assertTrue(Double.isNaN(cache.getLastWritten()));
        assertTrue(cache.shouldWrite(0.5));
    }

    @Test
    void customAndZeroEpsilon() {
        PowerCache wide = new PowerCache(0.1);
        wide.recordWritten(0.5);
        assertFalse(wide.shouldWrite(0.59));
        assertTrue(wide.shouldWrite(0.61));

        PowerCache exact = new PowerCache(0.0);
        exact.recordWritten(0.5);
        assertFalse(exact.shouldWrite(0.5));
        assertTrue(exact.shouldWrite(0.5000001));
    }

    @Test
    void rejectsBadEpsilon() {
        assertThrows(IllegalArgumentException.class, () -> new PowerCache(-0.1));
        assertThrows(IllegalArgumentException.class, () -> new PowerCache(Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> new PowerCache(Double.POSITIVE_INFINITY));
    }
}
