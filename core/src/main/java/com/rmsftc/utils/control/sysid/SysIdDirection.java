package com.rmsftc.utils.control.sysid;

/**
 * Which way a SysId test drives the mechanism. Tests run both ways
 * because friction and gravity are rarely symmetric — a lift that
 * falls with gravity going down behaves differently going up, and
 * fitting both directions together is what separates the
 * direction-dependent terms (kS) from the constant one (kG).
 */
public enum SysIdDirection {
    FORWARD(1.0),
    REVERSE(-1.0);

    private final double sign;

    SysIdDirection(double sign) { this.sign = sign; }

    /** +1 for {@link #FORWARD}, -1 for {@link #REVERSE}. */
    public double sign() { return sign; }

    public SysIdDirection opposite() {
        return this == FORWARD ? REVERSE : FORWARD;
    }
}
