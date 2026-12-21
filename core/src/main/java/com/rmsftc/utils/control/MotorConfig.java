package com.rmsftc.utils.control;

import com.rmsftc.utils.config.Configuration;
import com.rmsftc.utils.config.Configurator;
import com.rmsftc.utils.config.vars.Var;

/**
 * Facts about a motor itself — only {@code ticksPerRev} and
 * {@code maxVelocity}. Control gains do not live here; they belong to
 * the controller (see {@link VelocityController}).
 *
 * <pre>
 * MotorConfig motor = new MotorConfig(c -&gt; {
 *     c.ticksPerRev.set(537.7);   // for RPM conversion (0 = ask the motor)
 *     c.maxVelocity.set(2800.0);  // clamp target velocity, ticks/sec
 * });
 * </pre>
 *
 * <p>Defaults: {@code ticksPerRev} 0 meaning "read it from the motor
 * type", {@code maxVelocity} infinite (no clamp on the target velocity).
 *
 * <p><b>Shareable, unlike a controller.</b> One config may be shared
 * between motors of the same type; retuning a value here retunes every
 * motor using the config. That asymmetry is deliberate: a config is
 * stateless facts, while a {@link VelocityController} /
 * {@link PositionController} carries integral/derivative state and is
 * claimed by one actuator (a second claim throws; {@code copy()} for
 * another actuator with the same gains).
 *
 * <p>Note: the fields are assigned in {@link #defaults()}, not at
 * declaration — defaults() runs from the superclass constructor, before
 * field initializers run, so declaring them with initializers would
 * leave them null when defaults() executes.
 */
public class MotorConfig extends Configuration<MotorConfig> {
    /**
     * Encoder ticks per output-shaft revolution, for RPM conversion.
     * 0 (default) means read it from the motor's configuration type.
     */
    public Var<Double> ticksPerRev;
    /** Clamp on the magnitude of the target velocity, ticks/sec. Default infinite. */
    public Var<Double> maxVelocity;

    public MotorConfig() {
        this(config -> {});
    }

    public MotorConfig(Configurator<MotorConfig> configurator) {
        super(configurator);
    }

    @Override
    public void defaults() {
        ticksPerRev = new Var<>(0.0);
        maxVelocity = new Var<>(Double.POSITIVE_INFINITY);
    }

    /** An independent config with the same values (sharing is also fine; see above). */
    public MotorConfig copy() {
        return new MotorConfig(c -> {
            c.ticksPerRev.set(ticksPerRev.get());
            c.maxVelocity.set(maxVelocity.get());
        });
    }

    /** {@code targetTicksPerSecond} clamped to {@link #maxVelocity} (no clamp if infinite/negative). */
    public double clampVelocity(double targetTicksPerSecond) {
        double max = maxVelocity.get();
        if (Double.isFinite(max) && max >= 0.0) {
            return Math.max(-max, Math.min(max, targetTicksPerSecond));
        }
        return targetTicksPerSecond;
    }
}
