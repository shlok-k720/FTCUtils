package com.rmsftc.utils.config.vars;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * An immutable snapshot of named variables: encoded values plus encoded
 * provenance history, keyed by var name and sorted by name so stored
 * forms are deterministic and diffable. This is the only thing a
 * {@link VarStorage} reads and writes, which is what makes storages
 * swappable (file on the robot, in-memory in ftcsim or tests).
 *
 * <p>Build one from the live registry with {@link Variables#snapshot()},
 * or by hand to seed a storage. Apply one with
 * {@link Variables#restore(VarSnapshot, String)}.
 */
public final class VarSnapshot {
    private static final VarSnapshot EMPTY =
            new VarSnapshot(Collections.<StoredVar>emptyList());

    private final Map<String, StoredVar> byName;

    public VarSnapshot(Collection<StoredVar> storedVars) {
        Map<String, StoredVar> sorted = new TreeMap<>();
        if (storedVars != null) {
            for (StoredVar stored : storedVars) {
                if (stored == null) {
                    throw new IllegalArgumentException("Snapshot contains a null var");
                }
                if (sorted.put(stored.getName(), stored) != null) {
                    throw new IllegalArgumentException(
                            "Snapshot contains var '" + stored.getName() + "' twice");
                }
            }
        }
        this.byName = Collections.unmodifiableMap(new LinkedHashMap<>(sorted));
    }

    public static VarSnapshot empty() {
        return EMPTY;
    }

    /** The stored var with this name, or null when absent. */
    public StoredVar get(String name) {
        return byName.get(name);
    }

    public boolean contains(String name) {
        return byName.containsKey(name);
    }

    /** All var names, sorted. Unmodifiable. */
    public Set<String> names() {
        return byName.keySet();
    }

    /** All stored vars, sorted by name. Unmodifiable. */
    public List<StoredVar> storedVars() {
        return Collections.unmodifiableList(new ArrayList<>(byName.values()));
    }

    public int size() {
        return byName.size();
    }

    public boolean isEmpty() {
        return byName.isEmpty();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof VarSnapshot)) {
            return false;
        }
        return Objects.equals(byName, ((VarSnapshot) other).byName);
    }

    @Override
    public int hashCode() {
        return byName.hashCode();
    }

    @Override
    public String toString() {
        return "VarSnapshot" + byName.keySet();
    }
}
