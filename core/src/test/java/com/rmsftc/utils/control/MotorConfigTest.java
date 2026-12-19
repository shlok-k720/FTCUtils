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
}
