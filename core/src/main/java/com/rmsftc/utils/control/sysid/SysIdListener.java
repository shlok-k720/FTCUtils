package com.rmsftc.utils.control.sysid;

/**
 * Callbacks from a {@link SysIdRunner}, for telemetry, logging, or a
 * dashboard. All methods have empty defaults; implement the ones you
 * need. Callbacks run on whatever thread calls
 * {@link SysIdRunner#update(double)} (the OpMode loop), except
 * {@link #onAbort} for a user abort requested from another thread.
 */
public interface SysIdListener {
    default void onTestStart(SysIdTestType type, SysIdDirection direction) {}
    default void onSample(SysIdSample sample) {}
    default void onTestComplete(SysIdTestType type, SysIdDirection direction,
                                int sampleCount) {}
    default void onSequenceComplete(SysIdData data) {}
    default void onAbort(SysIdAbortReason reason, String detail) {}
}
