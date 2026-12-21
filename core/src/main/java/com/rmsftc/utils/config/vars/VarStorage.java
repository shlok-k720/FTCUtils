package com.rmsftc.utils.config.vars;

import java.io.IOException;

/**
 * Where variable snapshots live. The one seam between the variables
 * system and any backing store: swap implementations to swap where
 * tuning persists, with no other code changes.
 *
 * <ul>
 *   <li>On the robot: {@link FileVarStorage}.</li>
 *   <li>In ftcsim and tests: {@link InMemoryVarStorage} (seed it, run,
 *       then read back what the code saved).</li>
 *   <li>Anything else (dashboard service, shared preferences, a sim
 *       harness's own store): implement these two methods.</li>
 * </ul>
 *
 * <p>Implementations only move {@link VarSnapshot}s — encoded values
 * plus encoded provenance — never live {@link Var} objects. Wire one up
 * with {@link Variables#setStorage(VarStorage)} and
 * {@link Variables#save()} / {@link Variables#load()}, or pass it
 * directly to {@link Variables#saveTo(VarStorage)} /
 * {@link Variables#loadFrom(VarStorage)}.
 */
public interface VarStorage {

    /**
     * The last saved snapshot, or null when nothing has been saved yet
     * (for example the file does not exist). An empty snapshot means
     * "saved, with no vars in it" and is not the same as null.
     */
    VarSnapshot load() throws IOException;

    /** Replaces whatever was stored with {@code snapshot}. */
    void save(VarSnapshot snapshot) throws IOException;

    /** Forgets the stored snapshot, so {@link #load()} returns null. */
    default void clear() throws IOException {
        save(VarSnapshot.empty());
    }

    /** A short human-readable name for logs, for example a file path. */
    default String describe() {
        return getClass().getSimpleName();
    }
}
