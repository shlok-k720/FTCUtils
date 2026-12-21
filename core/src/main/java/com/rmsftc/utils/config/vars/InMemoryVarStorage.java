package com.rmsftc.utils.config.vars;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A {@link VarStorage} that keeps the snapshot in memory. This is the
 * ftcsim/test swap for {@link FileVarStorage}: seed it with the tuning
 * a run should start from, install it with
 * {@link Variables#setStorage(VarStorage)}, and read back what the code
 * saved with {@link #peek()} — no files touched.
 *
 * <pre>
 * InMemoryVarStorage storage = new InMemoryVarStorage();
 * storage.seed("Max speed", 0.6);
 * Variables.setStorage(storage);
 * Variables.load();   // Max speed is now 0.6
 * </pre>
 */
public class InMemoryVarStorage implements VarStorage {
    private VarSnapshot snapshot;

    public InMemoryVarStorage() {
        this(null);
    }

    /** Starts out holding {@code snapshot} (null means nothing saved). */
    public InMemoryVarStorage(VarSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    @Override
    public synchronized VarSnapshot load() {
        return snapshot;
    }

    @Override
    public synchronized void save(VarSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    @Override
    public synchronized void clear() {
        snapshot = null;
    }

    @Override
    public String describe() {
        return "in-memory";
    }

    /** What is currently stored, without going through {@link Variables}. */
    public synchronized VarSnapshot peek() {
        return snapshot;
    }

    /**
     * Seeds one var value into the stored snapshot, keeping any other
     * seeded vars. The value is encoded with the built-in codecs (or a
     * codec registered in {@link Variables}); an unencodable type
     * throws {@link IllegalArgumentException}. Seeding records no
     * provenance history — use {@link #seed(String, Object, String)}
     * to attribute the seeded value.
     */
    public synchronized void seed(String name, Object value) {
        seed(name, value, null);
    }

    /**
     * Like {@link #seed(String, Object)}, but the seeded value carries
     * one provenance entry (null -&gt; value, by {@code actor}, source
     * {@link VarChangeSource#SIMULATION}) so a later load's history
     * shows where the starting value came from.
     */
    public synchronized void seed(String name, Object value, String actor) {
        if (value == null) {
            throw new IllegalArgumentException("Cannot seed '" + name
                    + "' with null: the type would be unknown. "
                    + "Seed a typed snapshot instead.");
        }
        VarValueCodecs.Encoded encoded =
                VarValueCodecs.encode(value, Variables.codecsByClass());
        if (encoded == null) {
            throw new IllegalArgumentException("No codec for seeding '" + name
                    + "' with a " + value.getClass().getSimpleName()
                    + "; register one with Variables.registerValueCodec");
        }
        List<StoredVarChange> history = actor == null
                ? Collections.<StoredVarChange>emptyList()
                : Collections.singletonList(new StoredVarChange(actor,
                        Variables.nowMillis(), VarChangeSource.SIMULATION,
                        null, encoded.getValue()));
        List<StoredVar> stored = new ArrayList<>();
        if (snapshot != null) {
            for (StoredVar existing : snapshot.storedVars()) {
                if (!existing.getName().equals(name)) {
                    stored.add(existing);
                }
            }
        }
        stored.add(new StoredVar(name, encoded.getType(), encoded.getValue(), history));
        snapshot = new VarSnapshot(stored);
    }
}
