package com.rmsftc.utils.config.vars;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * One named variable as stored in a {@link VarSnapshot}: its name, a
 * type tag (for example {@code "double"} or {@code "enum:com.example.Mode"}),
 * its encoded value (null when the value is null), and its encoded
 * provenance history, oldest first.
 */
public final class StoredVar {
    private final String name;
    private final String type;
    private final String encodedValue;
    private final List<StoredVarChange> history;

    public StoredVar(String name, String type, String encodedValue,
                     List<StoredVarChange> history) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("Stored var name must not be empty");
        }
        if (type == null || type.isEmpty()) {
            throw new IllegalArgumentException(
                    "Stored var '" + name + "' type must not be empty");
        }
        this.name = name;
        this.type = type;
        this.encodedValue = encodedValue;
        this.history = history == null
                ? Collections.<StoredVarChange>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(history));
    }

    /** A stored var with no provenance history. */
    public StoredVar(String name, String type, String encodedValue) {
        this(name, type, encodedValue, null);
    }

    public String getName() {
        return name;
    }

    /** The type tag the encoded values are written in. */
    public String getType() {
        return type;
    }

    /** The encoded value, or null when the value is null. */
    public String getEncodedValue() {
        return encodedValue;
    }

    /** Encoded provenance, oldest first. Unmodifiable. */
    public List<StoredVarChange> getHistory() {
        return history;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof StoredVar)) {
            return false;
        }
        StoredVar that = (StoredVar) other;
        return Objects.equals(name, that.name)
                && Objects.equals(type, that.type)
                && Objects.equals(encodedValue, that.encodedValue)
                && Objects.equals(history, that.history);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, type, encodedValue, history);
    }

    @Override
    public String toString() {
        return "StoredVar('" + name + "' " + type + "=" + encodedValue
                + ", " + history.size() + " changes)";
    }
}
