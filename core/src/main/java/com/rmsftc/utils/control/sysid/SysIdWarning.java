package com.rmsftc.utils.control.sysid;

/**
 * Something about a SysId fit worth knowing before trusting the
 * gains. Typed labels, not strings, so robot code can react to them.
 */
public enum SysIdWarning {
    /** No quasistatic data: kS/kV come from the combined fit only. */
    NO_QUASISTATIC_DATA,
    /** No dynamic data: kA is weakly identified (little acceleration in the data). */
    NO_DYNAMIC_DATA,
    /** Only one direction was tested; friction/gravity asymmetry is invisible. */
    SINGLE_DIRECTION,
    /** R-squared below 0.9: the model does not explain the data well. */
    LOW_R_SQUARED,
    /** Very few usable samples after filtering. */
    FEW_SAMPLES,
    /** Fitted kS is negative, which static friction cannot be — check direction/wiring. */
    NEGATIVE_KS,
    /** Fitted kV is negative — check encoder direction vs power direction. */
    NEGATIVE_KV,
    /** Fitted kA is negative — check encoder direction vs power direction. */
    NEGATIVE_KA,
    /** A gravity term was requested but the data cannot separate it from kS. */
    GRAVITY_NOT_IDENTIFIABLE
}
