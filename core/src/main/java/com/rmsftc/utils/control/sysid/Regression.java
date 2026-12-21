package com.rmsftc.utils.control.sysid;

/**
 * Ordinary least-squares linear regression: given measurements
 * {@code y} and, for each measurement, the values of the terms that
 * are supposed to explain it ({@code x} rows), finds the coefficients
 * that best fit {@code y = c0*x0 + c1*x1 + ...} in the sense of
 * smallest squared error. This is the math under SysId: rows are
 * {@code [sign(velocity), velocity, acceleration]} and {@code y} is
 * commanded power, so the coefficients come out as kS, kV, kA.
 *
 * <p>Solved through the normal equations with Gaussian elimination
 * and partial pivoting — plenty for the handful of terms SysId fits.
 * Fit quality is reported as R&sup2; (1.0 = the model explains the
 * data perfectly, 0 = no better than guessing the mean) and RMSE
 * (typical prediction error, in y's units — power, for SysId).
 */
public final class Regression {
    private final double[] coefficients;
    private final double rSquared;
    private final double rmse;
    private final int sampleCount;

    private Regression(double[] coefficients, double rSquared, double rmse, int sampleCount) {
        this.coefficients = coefficients;
        this.rSquared = rSquared;
        this.rmse = rmse;
        this.sampleCount = sampleCount;
    }

    /**
     * Fits {@code y[i] ~= sum_j coefficients[j] * x[i][j]}.
     *
     * @throws IllegalArgumentException if there are fewer samples than
     *         terms, rows disagree in length, values are non-finite, or
     *         the terms are linearly dependent (e.g. a column that is
     *         always zero — no data actually exercised that term)
     */
    public static Regression fit(double[] y, double[][] x) {
        if (y == null || x == null || y.length != x.length) {
            throw new IllegalArgumentException("y and x must have the same length");
        }
        int n = y.length;
        if (n == 0) throw new IllegalArgumentException("no samples to fit");
        int terms = x[0].length;
        if (terms == 0) throw new IllegalArgumentException("no terms to fit");
        if (n < terms) {
            throw new IllegalArgumentException("need at least " + terms
                    + " samples to fit " + terms + " terms, got " + n);
        }
        // Normal equations: (X^T X) c = X^T y.
        double[][] a = new double[terms][terms];
        double[] b = new double[terms];
        for (int i = 0; i < n; i++) {
            if (x[i].length != terms) {
                throw new IllegalArgumentException("ragged x row " + i);
            }
            if (!Double.isFinite(y[i])) {
                throw new IllegalArgumentException("non-finite y at " + i);
            }
            for (int j = 0; j < terms; j++) {
                if (!Double.isFinite(x[i][j])) {
                    throw new IllegalArgumentException("non-finite x at " + i + "," + j);
                }
                b[j] += x[i][j] * y[i];
                for (int k = 0; k < terms; k++) {
                    a[j][k] += x[i][j] * x[i][k];
                }
            }
        }
        double[] coefficients = solve(a, b);

        double meanY = 0.0;
        for (double value : y) meanY += value;
        meanY /= n;
        double ssResidual = 0.0;
        double ssTotal = 0.0;
        for (int i = 0; i < n; i++) {
            double predicted = 0.0;
            for (int j = 0; j < terms; j++) predicted += coefficients[j] * x[i][j];
            double residual = y[i] - predicted;
            ssResidual += residual * residual;
            double fromMean = y[i] - meanY;
            ssTotal += fromMean * fromMean;
        }
        double rSquared = ssTotal <= 0.0
                ? (ssResidual <= 0.0 ? 1.0 : 0.0)
                : 1.0 - ssResidual / ssTotal;
        return new Regression(coefficients, rSquared, Math.sqrt(ssResidual / n), n);
    }

    private static double[] solve(double[][] a, double[] b) {
        int n = b.length;
        double[][] m = new double[n][n + 1];
        double scale = 0.0;
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            m[i][n] = b[i];
            for (int j = 0; j < n; j++) scale = Math.max(scale, Math.abs(a[i][j]));
        }
        if (scale <= 0.0) {
            throw new IllegalArgumentException(
                    "terms carry no signal (all-zero design matrix)");
        }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int row = col + 1; row < n; row++) {
                if (Math.abs(m[row][col]) > Math.abs(m[pivot][col])) pivot = row;
            }
            if (Math.abs(m[pivot][col]) <= 1e-12 * scale) {
                throw new IllegalArgumentException(
                        "terms are linearly dependent; the data does not "
                                + "separately exercise every term");
            }
            double[] swap = m[col]; m[col] = m[pivot]; m[pivot] = swap;
            for (int row = col + 1; row < n; row++) {
                double factor = m[row][col] / m[col][col];
                for (int k = col; k <= n; k++) m[row][k] -= factor * m[col][k];
            }
        }
        double[] result = new double[n];
        for (int row = n - 1; row >= 0; row--) {
            double sum = m[row][n];
            for (int k = row + 1; k < n; k++) sum -= m[row][k] * result[k];
            result[row] = sum / m[row][row];
        }
        return result;
    }

    public double[] getCoefficients() { return coefficients.clone(); }
    public double coefficient(int index) { return coefficients[index]; }
    public int termCount() { return coefficients.length; }

    /** 1.0 = perfect fit; below ~0.9 usually means the model or data is off. */
    public double getRSquared() { return rSquared; }

    /** Typical prediction error, in y's units. */
    public double getRmse() { return rmse; }

    public int getSampleCount() { return sampleCount; }

    /** Model prediction for one x row. */
    public double predict(double[] xRow) {
        double sum = 0.0;
        for (int j = 0; j < coefficients.length; j++) sum += coefficients[j] * xRow[j];
        return sum;
    }
}
