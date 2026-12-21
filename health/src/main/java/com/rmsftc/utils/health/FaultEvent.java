package com.rmsftc.utils.health;

/**
 * One transition in a {@link HealthFaultRegistry}, delivered to
 * {@link FaultListener}s and kept in the registry's bounded history.
 * {@code RAISED} is the inactive→active transition (the one worth
 * logging/alerting on); {@code REPEATED} is a re-raise while already
 * active, which only bumps the count.
 */
public final class FaultEvent {

    public enum Type {
        RAISED,
        REPEATED,
        CLEARED,
        ACKNOWLEDGED
    }

    private final Type type;
    private final HealthFault fault;
    private final long timestampNanos;

    FaultEvent(Type type, HealthFault fault, long timestampNanos) {
        this.type = type;
        this.fault = fault;
        this.timestampNanos = timestampNanos;
    }

    public Type getType() {
        return type;
    }

    /** The fault snapshot after the transition. */
    public HealthFault getFault() {
        return fault;
    }

    public long getTimestampNanos() {
        return timestampNanos;
    }

    @Override
    public String toString() {
        return type + " " + fault.line();
    }
}
