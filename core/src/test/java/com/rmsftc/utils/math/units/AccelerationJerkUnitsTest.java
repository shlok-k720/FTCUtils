package com.rmsftc.utils.math.units;

import com.rmsftc.utils.math.units.basic.AccelerationUnit;
import com.rmsftc.utils.math.units.basic.JerkUnit;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.TimeUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AccelerationJerkUnitsTest {

    @Test
    void accelerationConversions() {
        assertEquals(20, AccelerationUnit.ticksPerSecondSquared(560).of(11200)
                .convertTo(AccelerationUnit.REVOLUTIONS_PER_SECOND_SQUARED)
                .getValue(), 1e-12);
        assertEquals(1200, AccelerationUnit.REVOLUTIONS_PER_SECOND_SQUARED.of(20)
                .convertTo(AccelerationUnit.RPM_PER_SECOND).getValue(), 1e-9);
        assertEquals(360, AccelerationUnit.REVOLUTIONS_PER_SECOND_SQUARED.of(1)
                .convertTo(AccelerationUnit.DEGREES_PER_SECOND_SQUARED)
                .getValue(), 1e-12);
    }

    @Test
    void jerkConversions() {
        assertEquals(100, JerkUnit.ticksPerSecondCubed(560).of(56000)
                .convertTo(JerkUnit.REVOLUTIONS_PER_SECOND_CUBED).getValue(), 1e-12);
        assertEquals(720, JerkUnit.REVOLUTIONS_PER_SECOND_CUBED.of(2)
                .convertTo(JerkUnit.DEGREES_PER_SECOND_CUBED).getValue(), 1e-9);
    }

    @Test
    void unitFamilyChain() {
        // Position -> velocity -> acceleration -> jerk, same scale throughout.
        VelocityUnit velocity = PositionUnit.ticks(560).perSecond();
        AccelerationUnit acceleration = velocity.perSecond();
        JerkUnit jerk = acceleration.perSecond();
        assertEquals(560, acceleration.perRevPerSecondSquared(), 0.0);
        assertEquals(560, jerk.perRevPerSecondCubed(), 0.0);
        assertEquals(velocity, acceleration.velocityUnit());
        assertEquals(acceleration, jerk.accelerationUnit());
        assertEquals(PositionUnit.ticks(560).perRevolution(),
                velocity.positionUnit().perRevolution(), 0.0);
        // Per-minute forms.
        assertEquals(60, VelocityUnit.REVOLUTIONS_PER_SECOND.of(1)
                .convertTo(PositionUnit.REVOLUTION.per(TimeUnit.MINUTE))
                .getValue(), 1e-12);
    }

    @Test
    void invalidUnitsThrow() {
        assertThrows(IllegalArgumentException.class,
                () -> AccelerationUnit.ticksPerSecondSquared(0));
        assertThrows(IllegalArgumentException.class,
                () -> JerkUnit.of("x", -1));
    }
}
