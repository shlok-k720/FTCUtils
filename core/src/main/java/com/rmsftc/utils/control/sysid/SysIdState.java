package com.rmsftc.utils.control.sysid;

/** Where a {@link SysIdRunner} is in its sequence. */
public enum SysIdState {
    /** No sequence running (never started, or reset). */
    IDLE,
    /** A test is driving the mechanism. */
    RUNNING,
    /** Power-off pause between tests in a sequence. */
    COOLDOWN,
    /** The sequence ran to completion. Data is ready to analyze. */
    FINISHED,
    /** The sequence was stopped early — by the user or a safety limit. */
    ABORTED
}
