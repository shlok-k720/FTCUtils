package com.rmsftc.utils.control.sysid;

/** Why a SysId sequence stopped early. */
public enum SysIdAbortReason {
    /** The user (or dashboard) pressed stop/abort. */
    USER,
    /** Measured position left the configured bounds. */
    POSITION_BOUND,
    /** |velocity| exceeded the configured cap. */
    VELOCITY_LIMIT,
    /** Power applied, mechanism not moving after having moved: hard stop. */
    STALL,
    /** The calling loop stalled (one dt over the watchdog limit). */
    LOOP_STALLED,
    /** Position/velocity read NaN or infinity. */
    SENSOR_INVALID,
    /** The mechanism threw while being driven or read. */
    MECHANISM_ERROR
}
