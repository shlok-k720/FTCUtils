package com.rmsftc.utils.config.vars;

import java.util.Objects;

/**
 * One recorded change to a {@link Var}: who changed it, when, from what
 * value to what value, and through which source. This is the provenance
 * record kept in {@link Var#getHistory()} and persisted inside a
 * {@link VarSnapshot}.
 *
 * <p>Only sets that actually change the value are recorded; setting a
 * var to the value it already holds leaves no entry. The constructor's
 * initial value is not a change and is not recorded either.
 *
 * @param <T> the value type
 */
public final class VarChange<T> {
    private final String varName;
    private final T oldValue;
    private final T newValue;
    private final String actor;
    private final long timestampMillis;
    private final VarChangeSource source;

    public VarChange(String varName, T oldValue, T newValue, String actor,
                     long timestampMillis, VarChangeSource source) {
        this.varName = varName;
        this.oldValue = oldValue;
        this.newValue = newValue;
        this.actor = normalizeActor(actor);
        this.timestampMillis = timestampMillis;
        this.source = source == null ? VarChangeSource.UNKNOWN : source;
    }

    /** A blank or missing actor is recorded as {@code "unknown"}. */
    static String normalizeActor(String actor) {
        return actor == null || actor.trim().isEmpty() ? "unknown" : actor;
    }

    /** The var's name, or null when the var is unnamed. */
    public String getVarName() {
        return varName;
    }

    public T getOldValue() {
        return oldValue;
    }

    public T getNewValue() {
        return newValue;
    }

    /** Who made the change (a person, subsystem, or tool name). */
    public String getActor() {
        return actor;
    }

    /** When the change happened, wall-clock epoch milliseconds. */
    public long getTimestampMillis() {
        return timestampMillis;
    }

    /** Where the change came from. */
    public VarChangeSource getSource() {
        return source;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof VarChange)) {
            return false;
        }
        VarChange<?> that = (VarChange<?>) other;
        return timestampMillis == that.timestampMillis
                && Objects.equals(varName, that.varName)
                && Objects.equals(oldValue, that.oldValue)
                && Objects.equals(newValue, that.newValue)
                && Objects.equals(actor, that.actor)
                && source == that.source;
    }

    @Override
    public int hashCode() {
        return Objects.hash(varName, oldValue, newValue, actor,
                timestampMillis, source);
    }

    @Override
    public String toString() {
        return "VarChange(" + (varName == null ? "(unnamed)" : "'" + varName + "'")
                + " " + oldValue + " -> " + newValue
                + " by " + actor + " via " + source
                + " at " + timestampMillis + ")";
    }
}
