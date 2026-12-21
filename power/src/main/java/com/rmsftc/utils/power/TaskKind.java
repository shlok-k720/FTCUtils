package com.rmsftc.utils.power;

/**
 * What a scheduled hardware task does. Kind matters for ordering:
 * within one loop the {@link HardwareScheduler} runs reads before
 * writes (at equal priority), so decisions use this loop's sensor
 * values, and the dashboard can show read/write load separately.
 * Bulk reads are {@link #READ} — one bulk read replacing many
 * single reads is exactly the kind of thing to schedule.
 */
public enum TaskKind {
    /** Sensor/encoder/IMU reads, including hub bulk reads. */
    READ,
    /** Motor/servo/LED writes. */
    WRITE,
    /** Anything else: logging flushes, dashboard pushes, math. */
    OTHER
}
