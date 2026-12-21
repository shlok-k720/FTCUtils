package com.rmsftc.utils.config.vars;

import java.io.File;

/**
 * Factories for the built-in {@link VarStorage}s, so the robot/sim swap
 * is one line at the wiring site:
 *
 * <pre>
 * Variables.setStorage(sim ? VarStorages.inMemory()
 *                          : VarStorages.file("/sdcard/FIRST/variables.txt"));
 * </pre>
 */
public final class VarStorages {
    private VarStorages() {}

    /** In-memory storage for ftcsim and tests. */
    public static InMemoryVarStorage inMemory() {
        return new InMemoryVarStorage();
    }

    /** In-memory storage pre-seeded with a snapshot. */
    public static InMemoryVarStorage inMemory(VarSnapshot snapshot) {
        return new InMemoryVarStorage(snapshot);
    }

    /** File storage for the robot. */
    public static FileVarStorage file(File file) {
        return new FileVarStorage(file);
    }

    /** File storage for the robot. */
    public static FileVarStorage file(String path) {
        return new FileVarStorage(path);
    }
}
