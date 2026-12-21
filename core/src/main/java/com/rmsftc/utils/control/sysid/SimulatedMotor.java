package com.rmsftc.utils.control.sysid;

import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

import java.util.Objects;
import java.util.Random;

/**
 * A simulated mechanism with known feedforward gains — the plant
 * SysId is supposed to measure, run backwards:
 * {@code acceleration = (power - kS*sign(velocity) - kV*velocity - kG) / kA},
 * with static friction that holds the mechanism still until power
 * beats kS (plus gravity). Use it to practice the SysId workflow,
 * sanity-check a config's safety bounds before running them on the
 * real robot, or unit-test code that consumes SysId results.
 *
 * <pre>
 * SimulatedMotor plant = new SimulatedMotor(0.05, 1.0 / 2800, 0.0002);
 * SysIdRunner runner = new SysIdRunner(plant, SysIdConfig.builder()
 *         .allowUnboundedPosition().build());
 * runner.startAll();
 * while (runner.isRunning()) runner.update(0.02);
 * SysIdResult result = runner.analyze(); // recovers ~0.05, ~1/2800, ~0.0002
 * </pre>
 *
 * <p>Position/velocity are in whatever units the gains imply (ticks
 * and ticks/sec if kV is per tick/sec). Optional measurement noise
 * and encoder quantization make the fit work for its living.
 */
public class SimulatedMotor implements SysIdMechanism {
    private final double kS;
    private final double kV;
    private final double kA;
    private final double kG;
    private final PositionUnit positionUnit;
    private final VelocityUnit velocityUnit;

    private double power;
    private double position;
    private double velocity;
    private double velocityNoiseStdDev;
    private double positionQuantization;
    private Random noiseRandom;

    public SimulatedMotor(double kS, double kV, double kA) {
        this(kS, kV, kA, 0.0, PositionUnit.RAW, VelocityUnit.RAW_PER_SECOND);
    }

    public SimulatedMotor(double kS, double kV, double kA, double kG,
                          PositionUnit positionUnit, VelocityUnit velocityUnit) {
        if (!Double.isFinite(kS) || kS < 0.0) {
            throw new IllegalArgumentException("kS must be >= 0: " + kS);
        }
        if (!Double.isFinite(kV) || kV < 0.0) {
            throw new IllegalArgumentException("kV must be >= 0: " + kV);
        }
        if (!Double.isFinite(kA) || kA <= 0.0) {
            throw new IllegalArgumentException("kA must be positive: " + kA);
        }
        if (!Double.isFinite(kG)) {
            throw new IllegalArgumentException("kG must be finite: " + kG);
        }
        this.kS = kS;
        this.kV = kV;
        this.kA = kA;
        this.kG = kG;
        this.positionUnit = Objects.requireNonNull(positionUnit, "positionUnit");
        this.velocityUnit = Objects.requireNonNull(velocityUnit, "velocityUnit");
    }

    /** Adds Gaussian noise to reported velocity (seeded, so tests are repeatable). */
    public SimulatedMotor withVelocityNoise(double stdDev, long seed) {
        if (!Double.isFinite(stdDev) || stdDev < 0.0) {
            throw new IllegalArgumentException("stdDev must be >= 0: " + stdDev);
        }
        this.velocityNoiseStdDev = stdDev;
        this.noiseRandom = new Random(seed);
        return this;
    }

    /** Rounds reported position to this step (1.0 = whole encoder ticks). */
    public SimulatedMotor withPositionQuantization(double step) {
        if (!Double.isFinite(step) || step < 0.0) {
            throw new IllegalArgumentException("step must be >= 0: " + step);
        }
        this.positionQuantization = step;
        return this;
    }

    /** Teleports the simulation (e.g. back to the start of travel between tests). */
    public void setState(double position, double velocity) {
        this.position = position;
        this.velocity = velocity;
    }

    public double getKS() { return kS; }
    public double getKV() { return kV; }
    public double getKA() { return kA; }
    public double getKG() { return kG; }

    /** True (noise-free) velocity; {@link #getVelocity()} is what SysId sees. */
    public double getTrueVelocity() { return velocity; }
    public double getTruePosition() { return position; }
    public double getCommandedPower() { return power; }

    @Override public void setPower(double power) {
        this.power = Math.max(-1.0, Math.min(1.0, power));
    }

    @Override public void update(double dtSeconds) {
        if (!Double.isFinite(dtSeconds) || dtSeconds <= 0.0) return;
        // Substep so stiff plants (small kA) stay stable at loop dt.
        int steps = Math.max(1, (int) Math.ceil(dtSeconds / 0.001));
        double dt = dtSeconds / steps;
        for (int i = 0; i < steps; i++) {
            double net = power - kG - kV * velocity;
            double acceleration;
            if (velocity == 0.0 && Math.abs(net) <= kS) {
                acceleration = 0.0; // static friction holds
            } else {
                acceleration = (net - kS * Math.signum(
                        velocity != 0.0 ? velocity : net)) / kA;
            }
            double newVelocity = velocity + acceleration * dt;
            // Crossing zero under friction: stick instead of chattering.
            if (velocity != 0.0 && Math.signum(newVelocity) != Math.signum(velocity)
                    && Math.abs(power - kG) <= kS) {
                newVelocity = 0.0;
            }
            velocity = newVelocity;
            position += velocity * dt;
        }
    }

    @Override public void stopNow() {
        power = 0.0;
    }

    @Override public double getPosition() {
        if (positionQuantization > 0.0) {
            return Math.round(position / positionQuantization) * positionQuantization;
        }
        return position;
    }

    @Override public double getVelocity() {
        double reported = velocity;
        if (velocityNoiseStdDev > 0.0 && noiseRandom != null) {
            reported += noiseRandom.nextGaussian() * velocityNoiseStdDev;
        }
        return reported;
    }

    @Override public PositionUnit getPositionUnit() { return positionUnit; }
    @Override public VelocityUnit getVelocityUnit() { return velocityUnit; }
}
