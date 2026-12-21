package com.rmsftc.utils.config.vars;

import java.util.Objects;

/**
 * One provenance entry as stored in a {@link VarSnapshot}: the same
 * who/when/old/new/source as {@link VarChange}, but with the old and
 * new values already encoded to strings (null means the value was
 * null). Storage implementations only ever see this encoded form, never
 * live objects.
 */
public final class StoredVarChange {
    private final String actor;
    private final long timestampMillis;
    private final VarChangeSource source;
    private final String encodedOldValue;
    private final String encodedNewValue;

    public StoredVarChange(String actor, long timestampMillis,
                           VarChangeSource source,
                           String encodedOldValue, String encodedNewValue) {
        this.actor = VarChange.normalizeActor(actor);
        this.timestampMillis = timestampMillis;
        this.source = source == null ? VarChangeSource.UNKNOWN : source;
        this.encodedOldValue = encodedOldValue;
        this.encodedNewValue = encodedNewValue;
    }

    public String getActor() {
        return actor;
    }

    public long getTimestampMillis() {
        return timestampMillis;
    }

    public VarChangeSource getSource() {
        return source;
    }

    /** The encoded old value, or null when the old value was null. */
    public String getEncodedOldValue() {
        return encodedOldValue;
    }

    /** The encoded new value, or null when the new value was null. */
    public String getEncodedNewValue() {
        return encodedNewValue;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof StoredVarChange)) {
            return false;
        }
        StoredVarChange that = (StoredVarChange) other;
        return timestampMillis == that.timestampMillis
                && Objects.equals(actor, that.actor)
                && source == that.source
                && Objects.equals(encodedOldValue, that.encodedOldValue)
                && Objects.equals(encodedNewValue, that.encodedNewValue);
    }

    @Override
    public int hashCode() {
        return Objects.hash(actor, timestampMillis, source,
                encodedOldValue, encodedNewValue);
    }

    @Override
    public String toString() {
        return "StoredVarChange(" + encodedOldValue + " -> " + encodedNewValue
                + " by " + actor + " via " + source
                + " at " + timestampMillis + ")";
    }
}
