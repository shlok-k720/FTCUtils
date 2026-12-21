package com.rmsftc.utils.estimation;

/**
 * How fast the estimated pose is moving, in the field frame:
 * x/y velocity in inches per second, heading rate in radians per
 * second (counter-clockwise positive). Immutable.
 */
public final class PoseVelocity {

    private static final PoseVelocity ZERO = new PoseVelocity(0, 0, 0);

    private final double vxInchesPerSecond;
    private final double vyInchesPerSecond;
    private final double omegaRadiansPerSecond;

    public PoseVelocity(double vxInchesPerSecond, double vyInchesPerSecond,
                        double omegaRadiansPerSecond) {
        this.vxInchesPerSecond = vxInchesPerSecond;
        this.vyInchesPerSecond = vyInchesPerSecond;
        this.omegaRadiansPerSecond = omegaRadiansPerSecond;
    }

    public static PoseVelocity zero() {
        return ZERO;
    }

    public double vxInchesPerSecond() {
        return vxInchesPerSecond;
    }

    public double vyInchesPerSecond() {
        return vyInchesPerSecond;
    }

    public double omegaRadiansPerSecond() {
        return omegaRadiansPerSecond;
    }

    /** Straight-line speed in inches per second. */
    public double speedInchesPerSecond() {
        return Math.hypot(vxInchesPerSecond, vyInchesPerSecond);
    }

    @Override
    public String toString() {
        return "PoseVelocity[vx=" + vxInchesPerSecond + " in/s, vy="
                + vyInchesPerSecond + " in/s, omega="
                + omegaRadiansPerSecond + " rad/s]";
    }
}
