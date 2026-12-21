package com.rmsftc.utils.control.sysid;

import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

import java.util.Objects;

/**
 * One logged instant of a SysId test: what power (and voltage) was
 * commanded, and where the mechanism was and how fast it was moving.
 * Position/velocity are in the mechanism's own units, with the units
 * carried along so typed values can be recovered.
 */
public final class SysIdSample {
    public final SysIdTestType testType;
    public final SysIdDirection direction;
    /** Seconds since this test started. */
    public final double timeSeconds;
    /** Commanded motor power, -1..1 (after safety caps). */
    public final double power;
    /** Commanded voltage: power &times; battery voltage at sample time. */
    public final double voltage;
    public final double position;
    public final double velocity;
    public final PositionUnit positionUnit;
    public final VelocityUnit velocityUnit;

    public SysIdSample(SysIdTestType testType, SysIdDirection direction, double timeSeconds,
                       double power, double voltage, double position, double velocity,
                       PositionUnit positionUnit, VelocityUnit velocityUnit) {
        this.testType = Objects.requireNonNull(testType, "testType");
        this.direction = Objects.requireNonNull(direction, "direction");
        this.timeSeconds = timeSeconds;
        this.power = power;
        this.voltage = voltage;
        this.position = position;
        this.velocity = velocity;
        this.positionUnit = Objects.requireNonNull(positionUnit, "positionUnit");
        this.velocityUnit = Objects.requireNonNull(velocityUnit, "velocityUnit");
    }

    public NumericalValue<PositionUnit> positionValue() {
        return positionUnit.of(position);
    }

    public NumericalValue<VelocityUnit> velocityValue() {
        return velocityUnit.of(velocity);
    }

    @Override public String toString() {
        return "SysIdSample{" + testType + " " + direction + " t=" + timeSeconds
                + " power=" + power + " voltage=" + voltage
                + " position=" + position + " velocity=" + velocity + "}";
    }
}
