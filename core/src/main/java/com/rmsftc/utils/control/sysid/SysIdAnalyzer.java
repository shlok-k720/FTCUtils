package com.rmsftc.utils.control.sysid;

import com.rmsftc.utils.control.GravityMode;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Fits the feedforward model
 * {@code power = kS*sign(velocity) + kV*velocity + kA*acceleration (+ kG)}
 * to logged SysId data by linear regression.
 *
 * <p>The fit is one regression over all usable samples with the
 * acceleration term included — even quasistatic data accelerates a
 * little (velocity tracks the ramp), and leaving that term out
 * would bias kS by {@code kA * rampAcceleration}. The two test
 * shapes still matter: quasistatic data separates kS from kV, and
 * dynamic data is what identifies kA. With only quasistatic data,
 * kA is reported as 0 with a warning; with only dynamic data the
 * combined fit still runs, with a warning that kS/kV are less
 * cleanly separated.
 *
 * <p>Details that matter on real data:
 * <ul>
 *   <li>acceleration is a centered difference of velocity over a
 *       small window (encoder velocity is noisy; a raw one-step
 *       difference would bury kA in noise);</li>
 *   <li>samples near zero velocity are excluded — static friction
 *       makes the sign term meaningless there;</li>
 *   <li>optional robust re-fitting discards samples whose residual
 *       is several standard deviations out (a bumped robot, a
 *       dropped loop) and refits;</li>
 *   <li>an optional gravity term (constant for an elevator,
 *       cosine-of-angle for an arm) is fitted alongside, which needs
 *       both directions of travel to separate from kS.</li>
 * </ul>
 *
 * <pre>
 * SysIdResult result = SysIdAnalyzer.analyze(runner.getData());
 * System.out.println(result.summary());
 * result.applyTo(motor.getVelocityController());
 *
 * // Elevator, gravity fitted too:
 * SysIdResult lift = SysIdAnalyzer.analyze(data,
 *         SysIdAnalyzer.options().gravityConstant().build());
 * </pre>
 */
public final class SysIdAnalyzer {
    private SysIdAnalyzer() {}

    public static Options.Builder options() { return new Options.Builder(); }

    public static SysIdResult analyze(SysIdData data) {
        return analyze(data, Options.defaults());
    }

    public static SysIdResult analyze(SysIdData data, Options options) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(options, "options");
        if (data.isEmpty()) {
            throw new IllegalArgumentException("no SysId samples to analyze");
        }
        List<Row> rows = prepareRows(data, options);
        int excluded = data.size() - rows.size();
        if (rows.size() < 4) {
            throw new IllegalArgumentException("only " + rows.size()
                    + " usable SysId samples after filtering (velocity too low?); "
                    + "run longer tests or lower the velocity threshold");
        }

        Set<SysIdWarning> warnings = EnumSet.noneOf(SysIdWarning.class);
        boolean hasQuasistatic = any(rows, SysIdTestType.QUASISTATIC);
        boolean hasDynamic = any(rows, SysIdTestType.DYNAMIC);
        boolean bothDirections = anyDirection(rows, SysIdDirection.FORWARD)
                && anyDirection(rows, SysIdDirection.REVERSE);
        if (!hasQuasistatic) warnings.add(SysIdWarning.NO_QUASISTATIC_DATA);
        if (!hasDynamic) warnings.add(SysIdWarning.NO_DYNAMIC_DATA);
        if (!bothDirections) warnings.add(SysIdWarning.SINGLE_DIRECTION);
        if (rows.size() < 30) warnings.add(SysIdWarning.FEW_SAMPLES);

        boolean gravity = options.gravityMode != GravityMode.NONE;
        double kS, kV, kA, kG = 0.0;
        GravityMode fittedGravity = gravity ? options.gravityMode : GravityMode.NONE;

        if (!hasDynamic) {
            // Quasistatic only: no acceleration signal worth fitting.
            Regression quasistaticFit;
            try {
                quasistaticFit = robustFit(rows, options, false);
            } catch (IllegalArgumentException e) {
                if (!gravity) throw e;
                warnings.add(SysIdWarning.GRAVITY_NOT_IDENTIFIABLE);
                fittedGravity = GravityMode.NONE;
                quasistaticFit = robustFit(rows, options.withoutGravity(), false);
            }
            kS = quasistaticFit.coefficient(0);
            kV = quasistaticFit.coefficient(1);
            kA = 0.0;
            if (fittedGravity != GravityMode.NONE) kG = quasistaticFit.coefficient(2);
        } else {
            Regression combined;
            try {
                combined = robustFit(rows, options, true);
            } catch (IllegalArgumentException e) {
                if (!gravity) throw e;
                warnings.add(SysIdWarning.GRAVITY_NOT_IDENTIFIABLE);
                fittedGravity = GravityMode.NONE;
                combined = robustFit(rows, options.withoutGravity(), true);
            }
            kS = combined.coefficient(0);
            kV = combined.coefficient(1);
            kA = combined.coefficient(2);
            if (fittedGravity != GravityMode.NONE) kG = combined.coefficient(3);
        }

        // Score the final model on every usable sample.
        double meanPower = 0.0;
        for (Row row : rows) meanPower += row.power;
        meanPower /= rows.size();
        double ssResidual = 0.0;
        double ssTotal = 0.0;
        for (Row row : rows) {
            double predicted = kS * Math.signum(row.velocity) + kV * row.velocity
                    + kA * row.acceleration
                    + (fittedGravity == GravityMode.NONE ? 0.0 : kG * row.gravityTerm);
            double residual = row.power - predicted;
            ssResidual += residual * residual;
            double fromMean = row.power - meanPower;
            ssTotal += fromMean * fromMean;
        }
        double rSquared = ssTotal <= 0.0 ? 0.0 : 1.0 - ssResidual / ssTotal;
        double rmse = Math.sqrt(ssResidual / rows.size());
        if (rSquared < 0.9) warnings.add(SysIdWarning.LOW_R_SQUARED);
        if (kS < 0.0) warnings.add(SysIdWarning.NEGATIVE_KS);
        if (kV < 0.0) warnings.add(SysIdWarning.NEGATIVE_KV);
        if (kA < 0.0) warnings.add(SysIdWarning.NEGATIVE_KA);

        SysIdSample first = data.getSamples().get(0);
        return new SysIdResult(kS, kV, kA, kG, fittedGravity, rSquared, rmse,
                rows.size(), excluded, options.nominalVoltage,
                first.positionUnit, first.velocityUnit, new ArrayList<>(warnings));
    }

    // ---- row preparation ----

    private static final class Row {
        final SysIdTestType type;
        final SysIdDirection direction;
        final double power;
        final double velocity;
        final double acceleration;
        final double gravityTerm;

        Row(SysIdSample sample, double acceleration, double gravityTerm) {
            this.type = sample.testType;
            this.direction = sample.direction;
            this.power = sample.power;
            this.velocity = sample.velocity;
            this.acceleration = acceleration;
            this.gravityTerm = gravityTerm;
        }
    }

    private static List<Row> prepareRows(SysIdData data, Options options) {
        List<SysIdSample> samples = data.getSamples();
        double peakVelocity = 0.0;
        for (SysIdSample s : samples) {
            if (Double.isFinite(s.velocity)) {
                peakVelocity = Math.max(peakVelocity, Math.abs(s.velocity));
            }
        }
        double threshold = Math.max(options.minVelocity,
                options.minVelocityFraction * peakVelocity);
        int halfWindow = Math.max(1, options.accelerationWindowSamples / 2);

        List<Row> rows = new ArrayList<>();
        int i = 0;
        while (i < samples.size()) {
            // One contiguous run of the same test+direction; never
            // difference velocity across a test boundary.
            int j = i;
            while (j < samples.size()
                    && samples.get(j).testType == samples.get(i).testType
                    && samples.get(j).direction == samples.get(i).direction) {
                j++;
            }
            for (int k = i; k < j; k++) {
                SysIdSample s = samples.get(k);
                if (!Double.isFinite(s.power) || !Double.isFinite(s.velocity)
                        || Math.abs(s.velocity) <= threshold) {
                    continue;
                }
                int lo = Math.max(i, k - halfWindow);
                int hi = Math.min(j - 1, k + halfWindow);
                double dt = samples.get(hi).timeSeconds - samples.get(lo).timeSeconds;
                double acceleration = dt > 0.0
                        ? (samples.get(hi).velocity - samples.get(lo).velocity) / dt
                        : 0.0;
                if (!Double.isFinite(acceleration)) continue;
                double gravityTerm = 0.0;
                if (options.gravityMode == GravityMode.CONSTANT) {
                    gravityTerm = 1.0;
                } else if (options.gravityMode == GravityMode.COSINE) {
                    gravityTerm = Math.cos(s.position * options.gravityAngleScale
                            + options.gravityAngleOffset);
                }
                rows.add(new Row(s, acceleration, gravityTerm));
            }
            i = j;
        }
        return rows;
    }

    private static List<Row> filter(List<Row> rows, SysIdTestType type) {
        List<Row> kept = new ArrayList<>();
        for (Row row : rows) if (row.type == type) kept.add(row);
        return kept;
    }

    private static boolean any(List<Row> rows, SysIdTestType type) {
        for (Row row : rows) if (row.type == type) return true;
        return false;
    }

    private static boolean anyDirection(List<Row> rows, SysIdDirection direction) {
        for (Row row : rows) if (row.direction == direction) return true;
        return false;
    }

    /**
     * Regression over rows; terms are [sign(v), v] plus acceleration
     * when {@code includeAcceleration}, plus the gravity term when
     * configured. Robust iterations drop large-residual outliers.
     */
    private static Regression robustFit(List<Row> rows, Options options,
                                        boolean includeAcceleration) {
        List<Row> current = rows;
        Regression fit = fitOnce(current, options, includeAcceleration);
        for (int iteration = 0; iteration < options.robustIterations; iteration++) {
            double sigma = fit.getRmse();
            if (sigma <= 0.0) break;
            List<Row> kept = new ArrayList<>();
            for (Row row : current) {
                double residual = row.power - fit.predict(terms(row, options,
                        includeAcceleration));
                if (Math.abs(residual) <= options.outlierSigma * sigma) kept.add(row);
            }
            if (kept.size() == current.size() || kept.size() < 8) break;
            current = kept;
            fit = fitOnce(current, options, includeAcceleration);
        }
        return fit;
    }

    private static double[] terms(Row row, Options options, boolean includeAcceleration) {
        boolean gravity = options.gravityMode != GravityMode.NONE;
        int count = 2 + (includeAcceleration ? 1 : 0) + (gravity ? 1 : 0);
        double[] terms = new double[count];
        terms[0] = Math.signum(row.velocity);
        terms[1] = row.velocity;
        int index = 2;
        if (includeAcceleration) terms[index++] = row.acceleration;
        if (gravity) terms[index] = row.gravityTerm;
        return terms;
    }

    private static Regression fitOnce(List<Row> rows, Options options,
                                      boolean includeAcceleration) {
        double[] y = new double[rows.size()];
        double[][] x = new double[rows.size()][];
        for (int i = 0; i < rows.size(); i++) {
            y[i] = rows.get(i).power;
            x[i] = terms(rows.get(i), options, includeAcceleration);
        }
        return Regression.fit(y, x);
    }

    /** Fit options; defaults suit encoder ticks/sec data. */
    public static final class Options {
        private final double minVelocity;
        private final double minVelocityFraction;
        private final int accelerationWindowSamples;
        private final int robustIterations;
        private final double outlierSigma;
        private final GravityMode gravityMode;
        private final double gravityAngleScale;
        private final double gravityAngleOffset;
        private final double nominalVoltage;

        private Options(Builder b) {
            this.minVelocity = b.minVelocity;
            this.minVelocityFraction = b.minVelocityFraction;
            this.accelerationWindowSamples = b.accelerationWindowSamples;
            this.robustIterations = b.robustIterations;
            this.outlierSigma = b.outlierSigma;
            this.gravityMode = b.gravityMode;
            this.gravityAngleScale = b.gravityAngleScale;
            this.gravityAngleOffset = b.gravityAngleOffset;
            this.nominalVoltage = b.nominalVoltage;
        }

        public static Options defaults() { return new Builder().build(); }

        private Options withoutGravity() {
            Builder b = new Builder();
            b.minVelocity = minVelocity;
            b.minVelocityFraction = minVelocityFraction;
            b.accelerationWindowSamples = accelerationWindowSamples;
            b.robustIterations = robustIterations;
            b.outlierSigma = outlierSigma;
            b.nominalVoltage = nominalVoltage;
            return b.build();
        }

        public static final class Builder {
            private double minVelocity = 0.0;
            private double minVelocityFraction = 0.02;
            private int accelerationWindowSamples = 5;
            private int robustIterations = 2;
            private double outlierSigma = 3.0;
            private GravityMode gravityMode = GravityMode.NONE;
            private double gravityAngleScale = 1.0;
            private double gravityAngleOffset = 0.0;
            private double nominalVoltage = 12.0;

            /**
             * Exclude samples with |velocity| at or below this
             * (mechanism units/sec). Default 0, combined with the
             * fraction below.
             */
            public Builder minVelocity(double value) {
                if (!Double.isFinite(value) || value < 0.0) {
                    throw new IllegalArgumentException("minVelocity must be >= 0: " + value);
                }
                this.minVelocity = value; return this;
            }

            /** Exclude samples below this fraction of peak velocity. Default 0.02. */
            public Builder minVelocityFraction(double value) {
                if (!Double.isFinite(value) || value < 0.0 || value >= 1.0) {
                    throw new IllegalArgumentException(
                            "minVelocityFraction must be in [0,1): " + value);
                }
                this.minVelocityFraction = value; return this;
            }

            /**
             * Velocity-difference window (samples) for acceleration.
             * Larger is smoother but lags fast changes. Default 5.
             */
            public Builder accelerationWindowSamples(int samples) {
                if (samples < 1) {
                    throw new IllegalArgumentException(
                            "accelerationWindowSamples must be >= 1: " + samples);
                }
                this.accelerationWindowSamples = samples; return this;
            }

            /** Outlier-rejection refits (0 disables). Default 2. */
            public Builder robustIterations(int iterations) {
                if (iterations < 0) {
                    throw new IllegalArgumentException(
                            "robustIterations must be >= 0: " + iterations);
                }
                this.robustIterations = iterations; return this;
            }

            /** Residuals beyond this many RMSEs are outliers. Default 3. */
            public Builder outlierSigma(double sigma) {
                if (!Double.isFinite(sigma) || sigma <= 0.0) {
                    throw new IllegalArgumentException("outlierSigma must be > 0: " + sigma);
                }
                this.outlierSigma = sigma; return this;
            }

            /** Fit a constant gravity term kG (elevator/lift). Needs both directions. */
            public Builder gravityConstant() {
                this.gravityMode = GravityMode.CONSTANT; return this;
            }

            /**
             * Fit an arm gravity term {@code kG*cos(position*angleScale
             * + angleOffset)}; angle 0 is arm-horizontal, in radians.
             */
            public Builder gravityArm(double angleScale, double angleOffset) {
                this.gravityMode = GravityMode.COSINE;
                this.gravityAngleScale = angleScale;
                this.gravityAngleOffset = angleOffset;
                return this;
            }

            /** Voltage the volt-gain accessors scale by. Default 12. */
            public Builder nominalVoltage(double volts) {
                if (!Double.isFinite(volts) || volts <= 0.0) {
                    throw new IllegalArgumentException(
                            "nominalVoltage must be positive: " + volts);
                }
                this.nominalVoltage = volts; return this;
            }

            public Options build() { return new Options(this); }
        }
    }
}
