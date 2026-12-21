package com.rmsftc.utils.ftc.sysid;

import com.rmsftc.utils.control.sysid.SysIdConfig;
import com.rmsftc.utils.control.sysid.SysIdMechanism;
import com.rmsftc.utils.control.sysid.SysIdRunner;
import com.rmsftc.utils.ftc.hardware.Actuator;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

import java.util.Objects;

/**
 * Adapts an {@link Actuator} (a {@code MotorEx}, a continuous
 * {@code ServoEx} with a sensor, ...) to the core
 * {@link SysIdMechanism} SysId drives: raw power out, position and
 * velocity in the actuator's own units back.
 *
 * <pre>
 * SysIdRunner runner = ActuatorSysIdMechanism.runner(liftMotor,
 *         SysIdConfig.builder().positionBounds(0, 3000).maxPower(0.6).build());
 * runner.startAll();
 * // in the loop: runner.update(dtSeconds);
 * </pre>
 *
 * <p>If the config has no position bounds but the actuator has
 * position limits set ({@code setPositionLimits}), those limits
 * become the SysId bounds — one less place for the numbers to
 * disagree. Explicit config bounds always win.
 *
 * <p>Note the actuator's limiter still applies on top of SysId's
 * power cap: a slow limiter rate will distort a dynamic step test.
 * For characterization, give the motor a fast (or no) limiter rate.
 */
public class ActuatorSysIdMechanism implements SysIdMechanism {
    private final Actuator actuator;

    public ActuatorSysIdMechanism(Actuator actuator) {
        this.actuator = Objects.requireNonNull(actuator, "actuator");
    }

    public Actuator getActuator() { return actuator; }

    /**
     * A runner over this actuator, filling position bounds from the
     * actuator's limits when the config does not set its own.
     */
    public static SysIdRunner runner(Actuator actuator, SysIdConfig config) {
        Objects.requireNonNull(actuator, "actuator");
        Objects.requireNonNull(config, "config");
        SysIdConfig effective = config;
        if (!config.hasPositionBounds() && !config.isAllowUnboundedPosition()) {
            double min = actuator.getPositionLimitMin();
            double max = actuator.getPositionLimitMax();
            if (Double.isFinite(min) && Double.isFinite(max) && min < max) {
                effective = config.withPositionBounds(min, max);
            }
        }
        return new SysIdRunner(new ActuatorSysIdMechanism(actuator), effective);
    }

    @Override public void setPower(double power) {
        actuator.setPower(power);
    }

    @Override public void update(double dtSeconds) {
        actuator.update(dtSeconds);
    }

    @Override public void stopNow() {
        actuator.stopNow();
    }

    @Override public double getPosition() {
        return actuator.getPosition();
    }

    @Override public double getVelocity() {
        return actuator.getVelocity();
    }

    @Override public PositionUnit getPositionUnit() {
        return actuator.getPositionUnit();
    }

    @Override public VelocityUnit getVelocityUnit() {
        return actuator.getVelocityUnit();
    }
}
