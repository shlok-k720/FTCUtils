package com.rmsftc.utils.control.sysid;

import com.rmsftc.utils.control.GravityMode;
import com.rmsftc.utils.control.PositionController;
import com.rmsftc.utils.control.VelocityController;
import com.rmsftc.utils.control.profile.ProfiledPositionController;
import com.rmsftc.utils.math.units.basic.AccelerationUnit;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The gains a SysId fit recovered, how well the model explained the
 * data, and ways to use the numbers: apply them straight to a
 * controller, or copy them into code as constants.
 *
 * <p>Gains are in <b>power</b> units, matching the controllers'
 * output: {@code power = kS*sign(velocity) + kV*velocity +
 * kA*acceleration (+ kG gravity)}, with velocity/acceleration in the
 * mechanism's units (ticks/sec and ticks/sec&sup2; for a motor).
 * {@link #kSVolts()} and friends give the WPILib-style volt version
 * at the nominal voltage the fit used. If you would rather state kV
 * per RPM than per tick/sec, {@link #kVIn(VelocityUnit)} converts.
 */
public final class SysIdResult {
    private final double kS;
    private final double kV;
    private final double kA;
    private final double kG;
    private final GravityMode gravityMode;
    private final double rSquared;
    private final double rmse;
    private final int sampleCount;
    private final int excludedCount;
    private final double nominalVoltage;
    private final PositionUnit positionUnit;
    private final VelocityUnit velocityUnit;
    private final List<SysIdWarning> warnings;

    SysIdResult(double kS, double kV, double kA, double kG, GravityMode gravityMode,
                double rSquared, double rmse, int sampleCount, int excludedCount,
                double nominalVoltage, PositionUnit positionUnit, VelocityUnit velocityUnit,
                List<SysIdWarning> warnings) {
        this.kS = kS;
        this.kV = kV;
        this.kA = kA;
        this.kG = kG;
        this.gravityMode = gravityMode;
        this.rSquared = rSquared;
        this.rmse = rmse;
        this.sampleCount = sampleCount;
        this.excludedCount = excludedCount;
        this.nominalVoltage = nominalVoltage;
        this.positionUnit = positionUnit;
        this.velocityUnit = velocityUnit;
        this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
    }

    /** Static-friction power. */
    public double getKS() { return kS; }

    /** Power per (velocity unit/sec) of velocity. */
    public double getKV() { return kV; }

    /** Power per (velocity unit/sec&sup2;) of acceleration. */
    public double getKA() { return kA; }

    /** Gravity power (0 unless a gravity term was fitted). */
    public double getKG() { return kG; }

    public GravityMode getGravityMode() { return gravityMode; }

    /** Fit quality: 1.0 is perfect; below ~0.9, read the warnings. */
    public double getRSquared() { return rSquared; }

    /** Typical power prediction error. */
    public double getRmse() { return rmse; }

    public int getSampleCount() { return sampleCount; }
    public int getExcludedCount() { return excludedCount; }
    public double getNominalVoltage() { return nominalVoltage; }
    public PositionUnit getPositionUnit() { return positionUnit; }
    public VelocityUnit getVelocityUnit() { return velocityUnit; }
    public List<SysIdWarning> getWarnings() { return warnings; }
    public boolean hasWarning(SysIdWarning warning) { return warnings.contains(warning); }

    /** kS in volts at the nominal voltage (WPILib-style gains). */
    public double kSVolts() { return kS * nominalVoltage; }
    public double kVVolts() { return kV * nominalVoltage; }
    public double kAVolts() { return kA * nominalVoltage; }
    public double kGVolts() { return kG * nominalVoltage; }

    /** kV restated per {@code unit} of velocity instead of the mechanism's unit. */
    public double kVIn(VelocityUnit unit) {
        return kV * velocityUnit.perRevPerSecond() / unit.perRevPerSecond();
    }

    /** kA restated per {@code unit} of acceleration. */
    public double kAIn(AccelerationUnit unit) {
        AccelerationUnit own = velocityUnit.perSecond();
        return kA * own.perRevPerSecondSquared() / unit.perRevPerSecondSquared();
    }

    /** Predicted power for a velocity/acceleration (no gravity term). */
    public double predictPower(double velocity, double acceleration) {
        return kS * Math.signum(velocity) + kV * velocity + kA * acceleration;
    }

    /** Fills in a velocity controller's feedforward gains. Returns it for chaining. */
    public VelocityController applyTo(VelocityController controller) {
        controller.kS.set(kS);
        controller.kV.set(kV);
        controller.kA.set(kA);
        return controller;
    }

    /** A fresh velocity controller with these feedforward gains (PID still to tune). */
    public VelocityController toVelocityController() {
        return applyTo(new VelocityController());
    }

    /**
     * Fills in a position controller's kS, and kG/gravity mode when a
     * gravity term was fitted. (Position controllers have no kV/kA;
     * those live on the profiled controller's feedforward.)
     */
    public PositionController applyTo(PositionController controller) {
        controller.kS.set(kS);
        if (gravityMode == GravityMode.CONSTANT) {
            controller.setGravityConstant(kG);
        } else if (gravityMode == GravityMode.COSINE) {
            // Angle scale/offset were fit options; the caller sets the
            // arm geometry, here only the magnitude lands.
            controller.kG.set(kG);
            controller.gravityMode.set(GravityMode.COSINE);
        }
        return controller;
    }

    /** A fresh position controller with kS (and gravity) filled in. */
    public PositionController toPositionController() {
        return applyTo(new PositionController());
    }

    /** Fills in a profiled controller's kS/kV/kA feedforward. */
    public ProfiledPositionController applyTo(ProfiledPositionController controller) {
        controller.kS.set(kS);
        controller.kV.set(kV);
        controller.kA.set(kA);
        return controller;
    }

    /** Java constants + controller setup, ready to paste. */
    public String toJavaCode() {
        StringBuilder code = new StringBuilder();
        code.append("// SysId fit: R^2=").append(format(rSquared))
                .append(", RMSE=").append(format(rmse))
                .append(" power, ").append(sampleCount).append(" samples, velocity in ")
                .append(velocityUnit.getName()).append('\n');
        code.append("double kS = ").append(format(kS)).append(";\n");
        code.append("double kV = ").append(format(kV)).append(";\n");
        code.append("double kA = ").append(format(kA)).append(";\n");
        if (gravityMode != GravityMode.NONE) {
            code.append("double kG = ").append(format(kG)).append(";\n");
        }
        code.append("VelocityController velocityController = new VelocityController(c -> {\n");
        code.append("    c.kS.set(kS);\n    c.kV.set(kV);\n    c.kA.set(kA);\n});\n");
        return code.toString();
    }

    /** Kotlin constants + controller setup, ready to paste. */
    public String toKotlinCode() {
        StringBuilder code = new StringBuilder();
        code.append("// SysId fit: R^2=").append(format(rSquared))
                .append(", RMSE=").append(format(rmse))
                .append(" power, ").append(sampleCount).append(" samples, velocity in ")
                .append(velocityUnit.getName()).append('\n');
        code.append("val kS = ").append(format(kS)).append('\n');
        code.append("val kV = ").append(format(kV)).append('\n');
        code.append("val kA = ").append(format(kA)).append('\n');
        if (gravityMode != GravityMode.NONE) {
            code.append("val kG = ").append(format(kG)).append('\n');
        }
        code.append("val velocityController = VelocityController {\n");
        code.append("    it.kS.set(kS); it.kV.set(kV); it.kA.set(kA)\n}\n");
        return code.toString();
    }

    /** One-line human summary, for telemetry/logs. */
    public String summary() {
        return String.format(Locale.ROOT,
                "kS=%.5g kV=%.5g kA=%.5g kG=%.5g R^2=%.4f RMSE=%.4g (%d samples%s)",
                kS, kV, kA, kG, rSquared, rmse, sampleCount,
                warnings.isEmpty() ? "" : ", warnings=" + warnings);
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.9g", value);
    }

    @Override public String toString() { return "SysIdResult{" + summary() + "}"; }
}
