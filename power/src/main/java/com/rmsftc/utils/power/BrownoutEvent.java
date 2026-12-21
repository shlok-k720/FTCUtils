package com.rmsftc.utils.power;

import java.util.Locale;

/** One brownout state transition. Immutable. */
public final class BrownoutEvent {
    private final BrownoutState fromState;
    private final BrownoutState toState;
    private final double voltage;
    private final double smoothedVoltage;
    private final long timestampNanos;

    public BrownoutEvent(BrownoutState fromState, BrownoutState toState,
                         double voltage, double smoothedVoltage,
                         long timestampNanos) {
        this.fromState = fromState;
        this.toState = toState;
        this.voltage = voltage;
        this.smoothedVoltage = smoothedVoltage;
        this.timestampNanos = timestampNanos;
    }

    public BrownoutState getFromState() { return fromState; }
    public BrownoutState getToState() { return toState; }
    /** Raw sample that completed the transition. */
    public double getVoltage() { return voltage; }
    /** Smoothed voltage the thresholds were compared against. */
    public double getSmoothedVoltage() { return smoothedVoltage; }
    public long getTimestampNanos() { return timestampNanos; }
    /** True when the transition is toward a worse state. */
    public boolean isWorsening() {
        return toState.ordinal() > fromState.ordinal();
    }

    public String line() {
        return String.format(Locale.ROOT, "Brownout %s -> %s at %.2fV (smoothed %.2fV)",
                fromState, toState, voltage, smoothedVoltage);
    }

    @Override public String toString() { return line(); }
}
