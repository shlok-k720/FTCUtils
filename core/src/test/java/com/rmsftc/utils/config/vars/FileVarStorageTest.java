package com.rmsftc.utils.config.vars;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileVarStorageTest {

    @TempDir
    File tempDir;

    @AfterEach
    void resetGlobals() {
        Variables.unlockAfterMatch("test-cleanup");
        Variables.setStorage(null);
        Variables.setAutoSave(false);
        Variables.setTimeMillisSupplier(null);
        Variables.setHistoryLimit(100);
    }

    private File varsFile() {
        return new File(tempDir, "variables.txt");
    }

    @Test
    void roundTripKeepsValuesHistoryAndSpecialCharacters() throws IOException {
        VarSnapshot snapshot = new VarSnapshot(Arrays.asList(
                new StoredVar("Max\tspeed", "double", "0.6", Arrays.asList(
                        new StoredVarChange("shlok", 1_000L,
                                VarChangeSource.DASHBOARD, "0.8", "0.6"),
                        new StoredVarChange("auto\nbot", 2_000L,
                                VarChangeSource.CODE, null, "0.6"))),
                new StoredVar("Label", "string", "back\\slash\ttab\nnewline π"),
                new StoredVar("Maybe", "double", null)));

        FileVarStorage storage = new FileVarStorage(varsFile());
        storage.save(snapshot);
        assertEquals(snapshot, storage.load());
        // Atomic save leaves no temp file behind.
        assertFalse(new File(tempDir, "variables.txt.tmp").exists());
        assertTrue(storage.describe().contains("variables.txt"));
    }

    @Test
    void missingAndEmptyFilesLoadAsNothingStored() throws IOException {
        FileVarStorage storage = new FileVarStorage(varsFile());
        assertNull(storage.load());

        Files.write(varsFile().toPath(), new byte[0]);
        assertNull(storage.load());
    }

    @Test
    void saveCreatesParentDirectoriesAndClearDeletes() throws IOException {
        File nested = new File(tempDir, "a/b/variables.txt");
        FileVarStorage storage = new FileVarStorage(nested.getPath());
        storage.save(VarSnapshot.empty());
        assertTrue(nested.exists());
        assertEquals(VarSnapshot.empty(), storage.load());

        storage.clear();
        assertFalse(nested.exists());
        assertNull(storage.load());
        storage.clear(); // already gone: still fine
    }

    @Test
    void overwriteReplacesThePreviousSnapshot() throws IOException {
        FileVarStorage storage = new FileVarStorage(varsFile());
        storage.save(new VarSnapshot(Collections.singletonList(
                new StoredVar("File speed", "double", "0.8"))));
        storage.save(new VarSnapshot(Collections.singletonList(
                new StoredVar("File speed", "double", "0.6"))));
        assertEquals("0.6", storage.load().get("File speed").getEncodedValue());
    }

    @Test
    void malformedFilesThrowWithTheLineNumber() throws IOException {
        assertMalformed("not the header\n", "line 1");
        assertMalformed("# FTCUtils variables v1\nbogus\tline\n", "line 2");
        assertMalformed("# FTCUtils variables v1\n"
                + "change\tX\t1\tactor\tCODE\t1\t0.1\t1\t0.2\n", "line 2");
        assertMalformed("# FTCUtils variables v1\n"
                + "var\tX\tdouble\t1\t0.5\n"
                + "change\tX\t1\tactor\tNOPE\t1\t0.1\t1\t0.2\n", "line 3");
        assertMalformed("# FTCUtils variables v1\n"
                + "var\tX\tstring\t1\tbad\\qescape\n", "line 2");
        assertMalformed("# FTCUtils variables v1\n"
                + "var\tX\tdouble\t2\t0.5\n", "line 2");
    }

    private void assertMalformed(String content, String expectedInMessage)
            throws IOException {
        Files.write(varsFile().toPath(), content.getBytes(StandardCharsets.UTF_8));
        IOException thrown = assertThrows(IOException.class,
                () -> new FileVarStorage(varsFile()).load());
        assertTrue(thrown.getMessage().contains(expectedInMessage),
                thrown.getMessage());
    }

    @Test
    void variablesSaveAndLoadThroughAFile() throws IOException {
        Var<Double> var = new Var<>("File gain", 0.5);
        var.set(0.7, "shlok", VarChangeSource.DASHBOARD);
        FileVarStorage storage = VarStorages.file(varsFile());

        Variables.saveTo(storage);
        var.set(0.1);
        var.clearHistory();

        VarLoadResult result = Variables.loadFrom(storage, "boot");
        assertTrue(result.getAppliedNames().contains("File gain"));
        assertEquals(0.7, var.get());
        assertEquals("shlok", var.getHistory().get(0).getActor());
        assertEquals(VarChangeSource.PERSISTENCE, var.getLastChange().getSource());
    }
}
