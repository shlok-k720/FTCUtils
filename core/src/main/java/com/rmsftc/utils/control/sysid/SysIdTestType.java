package com.rmsftc.utils.control.sysid;

/**
 * The two SysId test shapes, as in WPILib's SysId tool.
 *
 * <p>The model being measured is
 * {@code power = kS*sign(velocity) + kV*velocity + kA*acceleration}
 * (plus an optional gravity term kG): kS is the power that just
 * overcomes static friction, kV the extra power per unit of speed,
 * kA the extra power per unit of acceleration. Each test isolates
 * different terms:
 */
public enum SysIdTestType {
    /**
     * Power ramps up very slowly, so acceleration stays near zero and
     * the data traces out kS and kV: at each speed, the power that
     * holds that speed.
     */
    QUASISTATIC,
    /**
     * Power steps straight to a fixed value, so the mechanism
     * accelerates hard; how fast it accelerates reveals kA.
     */
    DYNAMIC
}
