package com.rmsftc.utils.power.caching;

/**
 * What a {@link WriteCoalescer} channel drives. Kind matters for
 * two Photon-style switches: whether that kind may be flushed in
 * parallel across hubs ({@link WriteCoalescer#setParallelizeMotors},
 * {@link WriteCoalescer#setParallelizeServos}), and the default
 * zero-bypass rule (a motor commanded to exact zero always writes,
 * so stopping is never coalesced away; a servo position of 0 is an
 * ordinary position).
 */
public enum WriteKind {
    /** DC motor power. Zero always writes by default. */
    MOTOR,
    /** Standard servo position (usually 0..1). */
    SERVO,
    /** Continuous-rotation servo power. Zero always writes by default. */
    CR_SERVO,
    /** Anything else: LEDs, pneumatics-as-double, custom outputs. */
    OTHER
}
