package com.rmsftc.utils.estimation;

/**
 * How wrong a pose typically is, per axis: a standard deviation for x
 * and y (inches) and for heading (radians). Smaller means "trust this
 * more". Used for odometry uncertainty, vision uncertainty, and the
 * estimator's starting uncertainty.
 *
 * <p>Immutable. All values must be finite and &gt;= 0; a zero std dev
 * means "this axis is exact".
 */
public final class PoseStdDevs {

    private final double xInches;
    private final double yInches;
    private final double headingRadians;

    public PoseStdDevs(double xInches, double yInches, double headingRadians) {
        requireValid("xInches", xInches);
        requireValid("yInches", yInches);
        requireValid("headingRadians", headingRadians);
        this.xInches = xInches;
        this.yInches = yInches;
        this.headingRadians = headingRadians;
    }

    /** Same x/y std dev, heading given in degrees for convenience. */
    public static PoseStdDevs inchesAndDegrees(double xyInches, double headingDegrees) {
        return new PoseStdDevs(xyInches, xyInches, Math.toRadians(headingDegrees));
    }

    /** Per-axis values, heading given in degrees for convenience. */
    public static PoseStdDevs of(double xInches, double yInches, double headingDegrees) {
        return new PoseStdDevs(xInches, yInches, Math.toRadians(headingDegrees));
    }

    public double xInches() {
        return xInches;
    }

    public double yInches() {
        return yInches;
    }

    public double headingRadians() {
        return headingRadians;
    }

    public double headingDegrees() {
        return Math.toDegrees(headingRadians);
    }

    /** Variance (std dev squared) for an axis: 0 = x, 1 = y, 2 = heading. */
    double variance(int axis) {
        double std = axis == 0 ? xInches : axis == 1 ? yInches : headingRadians;
        return std * std;
    }

    private static void requireValid(String name, double value) {
        if (Double.isNaN(value) || Double.isInfinite(value) || value < 0) {
            throw new IllegalArgumentException(
                    name + " must be finite and >= 0, was " + value);
        }
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof PoseStdDevs)) return false;
        PoseStdDevs that = (PoseStdDevs) other;
        return Double.compare(xInches, that.xInches) == 0
                && Double.compare(yInches, that.yInches) == 0
                && Double.compare(headingRadians, that.headingRadians) == 0;
    }

    @Override
    public int hashCode() {
        long bits = Double.doubleToLongBits(xInches);
        bits = 31 * bits + Double.doubleToLongBits(yInches);
        bits = 31 * bits + Double.doubleToLongBits(headingRadians);
        return (int) (bits ^ (bits >>> 32));
    }

    @Override
    public String toString() {
        return "PoseStdDevs[x=" + xInches + " in, y=" + yInches
                + " in, heading=" + headingDegrees() + " deg]";
    }
}
