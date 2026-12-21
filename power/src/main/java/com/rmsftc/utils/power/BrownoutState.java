package com.rmsftc.utils.power;

/**
 * How bad the battery voltage is right now, as decided by
 * {@link BrownoutDetector}. Ordered worst-last: {@link #isAtLeast}
 * compares severity, so {@code state.isAtLeast(WARNING)} means
 * "warning or critical".
 */
public enum BrownoutState {
    /** Voltage is healthy. No derating. */
    NORMAL,
    /** Voltage is sagging under load. Shed or derate non-essential work. */
    WARNING,
    /**
     * Voltage is near hub brownout / disconnect territory. Derate
     * hard; only critical mechanisms should draw serious current.
     */
    CRITICAL;

    /** True when this state is at least as severe as {@code other}. */
    public boolean isAtLeast(BrownoutState other) {
        return ordinal() >= other.ordinal();
    }

    /** True for {@link #WARNING} and {@link #CRITICAL}. */
    public boolean isBrownout() {
        return this != NORMAL;
    }
}
