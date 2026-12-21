package com.rmsftc.utils.control;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MotorConfigTest {

    @Test
    void defaultsAreAskMotorAndNoClamp() {
        MotorConfig config = new MotorConfig();
        assertEquals(0.0, config.ticksPerRev.get());
        assertEquals(Double.POSITIVE_INFINITY, config.maxVelocity.get());
        assertEquals(99999.0, config.clampVelocity(99999.0), 0.0);
        assertEquals(-99999.0, config.clampVelocity(-99999.0), 0.0);
    }

    @Test
    void clampVelocityUsesMaxVelocity() {
        MotorConfig config = new MotorConfig(c -> {
            c.ticksPerRev.set(537.7);
            c.maxVelocity.set(1400.0);
        });
        assertEquals(537.7, config.ticksPerRev.get());
        assertEquals(1400.0, config.clampVelocity(2800.0), 0.0);
        assertEquals(-1400.0, config.clampVelocity(-2800.0), 0.0);
        assertEquals(700.0, config.clampVelocity(700.0), 0.0);
        // Live retune.
        config.maxVelocity.set(700.0);
        assertEquals(700.0, config.clampVelocity(2800.0), 0.0);
    }

    @Test
    void shareableAndCopyIndependent() {
        // Config is shareable facts: one instance, live retune seen by
        // every holder; copy() snapshots values independently.
        MotorConfig shared = new MotorConfig(c -> c.maxVelocity.set(1000.0));
        MotorConfig copy = shared.copy();
        shared.maxVelocity.set(500.0);
        assertEquals(500.0, shared.clampVelocity(2000.0), 0.0);
        assertEquals(1000.0, copy.clampVelocity(2000.0), 0.0);
    }
}
