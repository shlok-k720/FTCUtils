package com.rmsftc.utils.config.vars;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VarPersistenceTest {

    enum Mode { LOW, HIGH }

    static final class Offset {
        final double x;
        final double y;

        Offset(double x, double y) {
            this.x = x;
            this.y = y;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Offset)) {
                return false;
            }
            Offset that = (Offset) other;
            return x == that.x && y == that.y;
        }

        @Override
        public int hashCode() {
            return Objects.hash(x, y);
        }
    }

    @AfterEach
    void resetGlobals() {
        Variables.unlockAfterMatch("test-cleanup");
        Variables.setStorage(null);
        Variables.setAutoSave(false);
        Variables.setTimeMillisSupplier(null);
        Variables.setHistoryLimit(100);
        Variables.unregisterValueCodec(Offset.class);
    }

    @Test
    void roundTripThroughInMemoryStorageKeepsValuesAndProvenance()
            throws IOException {
        Var<Double> speed = new Var<>("Persist speed", 0.8, Validator.inRange(0.0, 1.0));
        Var<Integer> count = new Var<>("Persist count", 3);
        Var<Boolean> flag = new Var<>("Persist flag", true);
        Var<String> text = new Var<>("Persist text", "hello");
        Var<Mode> mode = new Var<>("Persist mode", Mode.LOW);
        speed.set(0.6, "shlok", VarChangeSource.DASHBOARD);
        text.set("tabs\tand\nnewlines\\and unicode π");
        mode.set(Mode.HIGH, "auto", VarChangeSource.CODE);

        InMemoryVarStorage storage = new InMemoryVarStorage();
        Variables.saveTo(storage);

        speed.set(0.9);
        count.set(9);
        flag.set(false);
        text.set("changed");
        mode.set(Mode.LOW);
        speed.clearHistory();

        VarLoadResult result = Variables.loadFrom(storage, "boot");
        assertTrue(result.getAppliedNames().containsAll(Arrays.asList(
                "Persist speed", "Persist count", "Persist flag",
                "Persist text", "Persist mode")));
        assertEquals(0.6, speed.get());
        assertEquals(3, count.get());
        assertEquals(true, flag.get());
        assertEquals("tabs\tand\nnewlines\\and unicode π", text.get());
        assertEquals(Mode.HIGH, mode.get());

        // Stored history came back, plus the load itself as an entry.
        assertEquals(2, speed.getHistory().size());
        assertEquals("shlok", speed.getHistory().get(0).getActor());
        assertEquals(VarChangeSource.DASHBOARD, speed.getHistory().get(0).getSource());
        VarChange<Double> load = speed.getLastChange();
        assertEquals("boot", load.getActor());
        assertEquals(VarChangeSource.PERSISTENCE, load.getSource());
        assertEquals(0.9, load.getOldValue());
        assertEquals(0.6, load.getNewValue());
    }

    @Test
    void seededStorageLoadsAndUnknownNamesAreSkipped() throws IOException {
        Var<Double> speed = new Var<>("Persist seeded", 0.8);
        InMemoryVarStorage storage = new InMemoryVarStorage();
        storage.seed("Persist seeded", 0.25, "ftcsim");
        storage.seed("Persist no such var", 1.0);

        VarLoadResult result = Variables.loadFrom(storage);
        assertEquals(0.25, speed.get());
        assertTrue(result.getAppliedNames().contains("Persist seeded"));
        assertTrue(result.getSkippedUnknownNames().contains("Persist no such var"));
        // The seed's provenance is in the history, then the load entry.
        assertEquals("ftcsim", speed.getHistory().get(0).getActor());
        assertEquals(VarChangeSource.SIMULATION, speed.getHistory().get(0).getSource());
        assertNull(speed.getHistory().get(0).getOldValue());
        assertEquals(VarChangeSource.PERSISTENCE, speed.getLastChange().getSource());
    }

    @Test
    void numericValuesCoerceAcrossNumericTypes() throws IOException {
        Var<Double> gain = new Var<>("Persist gain", 0.5);
        Var<Integer> steps = new Var<>("Persist steps", 1);
        InMemoryVarStorage storage = new InMemoryVarStorage();
        storage.seed("Persist gain", 2);       // int into a Double var
        storage.seed("Persist steps", 4.0);    // double into an Integer var

        Variables.loadFrom(storage);
        assertEquals(2.0, gain.get());
        assertEquals(4, steps.get());
    }

    @Test
    void badSnapshotAppliesNothing() {
        Var<Double> good = new Var<>("Persist good", 0.5);
        Var<Double> guarded = new Var<>("Persist guarded", 0.5,
                Validator.inRange(0.0, 1.0));
        VarSnapshot bad = new VarSnapshot(Arrays.asList(
                new StoredVar("Persist good", "double", "0.9"),
                new StoredVar("Persist guarded", "double", "7.5")));

        VarStorageException thrown = assertThrows(VarStorageException.class,
                () -> Variables.restore(bad));
        assertTrue(thrown.getMessage().contains("Persist guarded"));
        assertEquals(0.5, good.get());
        assertEquals(0.5, guarded.get());
        assertTrue(good.getHistory().isEmpty());
    }

    @Test
    void typeMismatchAppliesNothing() {
        Var<Double> var = new Var<>("Persist typed", 0.5);
        VarSnapshot bad = new VarSnapshot(Collections.singletonList(
                new StoredVar("Persist typed", "string", "fast")));
        assertThrows(VarStorageException.class, () -> Variables.restore(bad));
        assertEquals(0.5, var.get());
    }

    @Test
    void immutableVarsAreSkippedNotPersistedAndNotRestored() throws IOException {
        Var<Double> fixed = new Var<>("Persist fixed", 1.0);
        Var<Double> live = new Var<>("Persist live", 2.0);
        fixed.makeFinal();

        InMemoryVarStorage storage = new InMemoryVarStorage();
        Variables.saveTo(storage);
        assertNull(storage.peek().get("Persist fixed"));
        assertEquals("2.0", storage.peek().get("Persist live").getEncodedValue());

        VarSnapshot snapshot = new VarSnapshot(Arrays.asList(
                new StoredVar("Persist fixed", "double", "9.0"),
                new StoredVar("Persist live", "double", "3.0")));
        VarLoadResult result = Variables.restore(snapshot);
        assertTrue(result.getSkippedImmutableNames().contains("Persist fixed"));
        assertTrue(result.getAppliedNames().contains("Persist live"));
        assertEquals(1.0, fixed.get());
        assertEquals(3.0, live.get());
        fixed.makeMutable();
    }

    @Test
    void duplicateNamesNewestRegistrationWins() throws IOException {
        Var<Double> older = new Var<>("Persist dup", 1.0);
        Var<Double> newer = new Var<>("Persist dup", 2.0);
        assertSame(newer, Variables.find("Persist dup"));

        InMemoryVarStorage storage = new InMemoryVarStorage();
        Variables.saveTo(storage);
        assertEquals("2.0", storage.peek().get("Persist dup").getEncodedValue());

        newer.set(5.0);
        Variables.loadFrom(storage);
        assertEquals(2.0, newer.get());
        assertEquals(1.0, older.get());
    }

    @Test
    void nullValuePersistsWhenTypeIsKnownFromHistory() throws IOException {
        Var<Double> var = new Var<>("Persist nullable", 1.5);
        var.set(null, "shlok", VarChangeSource.DASHBOARD);

        InMemoryVarStorage storage = new InMemoryVarStorage();
        Variables.saveTo(storage);
        assertEquals("double", storage.peek().get("Persist nullable").getType());
        assertNull(storage.peek().get("Persist nullable").getEncodedValue());

        var.set(2.5);
        Variables.loadFrom(storage);
        assertNull(var.get());
    }

    @Test
    void unsupportedTypeIsSkippedAndCustomCodecPersists() throws IOException {
        Var<StringBuilder> unsupported =
                new Var<>("Persist unsupported", new StringBuilder("x"));
        Var<Offset> offset = new Var<>("Persist offset", new Offset(1.0, 2.0));

        InMemoryVarStorage storage = new InMemoryVarStorage();
        Variables.saveTo(storage);
        assertNull(storage.peek().get("Persist unsupported"));
        assertNull(storage.peek().get("Persist offset"));

        Variables.registerValueCodec(new VarValueCodec<Offset>() {
            @Override public String typeId() { return "test-offset"; }
            @Override public Class<Offset> type() { return Offset.class; }
            @Override public String encode(Offset value) {
                return value.x + "," + value.y;
            }
            @Override public Offset decode(String encoded) {
                String[] parts = encoded.split(",");
                return new Offset(Double.parseDouble(parts[0]),
                        Double.parseDouble(parts[1]));
            }
        });
        Variables.saveTo(storage);
        assertEquals("1.0,2.0",
                storage.peek().get("Persist offset").getEncodedValue());

        offset.set(new Offset(9.0, 9.0));
        Variables.loadFrom(storage);
        assertEquals(new Offset(1.0, 2.0), offset.get());

        // Built-in tags cannot be claimed by a custom codec.
        assertThrows(IllegalArgumentException.class, () ->
                Variables.registerValueCodec(new VarValueCodec<Offset>() {
                    @Override public String typeId() { return "double"; }
                    @Override public Class<Offset> type() { return Offset.class; }
                    @Override public String encode(Offset value) { return ""; }
                    @Override public Offset decode(String encoded) { return null; }
                }));

        Variables.finalizeVariable(unsupported);
        Variables.finalizeVariable(offset);
    }

    @Test
    void configuredStorageSaveLoadAndAutoSave() throws IOException {
        Var<Double> var = new Var<>("Persist auto", 0.8);
        InMemoryVarStorage storage = new InMemoryVarStorage();
        Variables.setStorage(storage);
        assertSame(storage, Variables.getStorage());

        // Nothing stored yet: empty result, not an error.
        assertTrue(Variables.load().isEmpty());

        Variables.setAutoSave(true);
        var.set(0.6, "shlok", VarChangeSource.DASHBOARD);
        assertEquals("0.6", storage.peek().get("Persist auto").getEncodedValue());
        VarSnapshot saved = storage.peek();
        var.set(0.6); // no change: no auto-save
        assertSame(saved, storage.peek());

        Variables.setAutoSave(false);
        var.set(0.4);
        assertEquals("0.6", storage.peek().get("Persist auto").getEncodedValue());

        Variables.load();
        assertEquals(0.6, var.get());
    }

    @Test
    void autoSaveFailureIsLoggedNotThrown() {
        Var<Double> var = new Var<>("Persist autosave fail", 1.0);
        Variables.setStorage(new VarStorage() {
            @Override public VarSnapshot load() { return null; }
            @Override public void save(VarSnapshot snapshot) throws IOException {
                throw new IOException("disk full");
            }
            @Override public String describe() { return "broken"; }
        });
        Variables.setAutoSave(true);
        var.set(2.0);
        assertEquals(2.0, var.get());
        assertEquals(1, var.getHistory().size());
    }

    @Test
    void saveAndLoadWithoutStorageThrow() {
        Variables.setStorage(null);
        assertThrows(IllegalStateException.class, Variables::save);
        assertThrows(IllegalStateException.class, Variables::load);
    }

    @Test
    void unchangedLoadRestoresHistoryWithoutALoadEntry() {
        Var<Double> var = new Var<>("Persist unchanged", 0.5);
        var.set(0.6, "shlok", VarChangeSource.DASHBOARD);
        VarSnapshot snapshot = Variables.snapshot();
        var.clearHistory();

        VarLoadResult result = Variables.restore(snapshot, "boot");
        assertTrue(result.getUnchangedNames().contains("Persist unchanged"));
        assertFalse(result.getAppliedNames().contains("Persist unchanged"));
        assertEquals(1, var.getHistory().size());
        assertEquals("shlok", var.getLastChange().getActor());
    }

    @Test
    void snapshotIsSortedAndRejectsDuplicates() {
        new Var<>("Persist zeta", 1.0);
        new Var<>("Persist alpha", 2.0);
        VarSnapshot snapshot = Variables.snapshot();
        assertTrue(snapshot.contains("Persist alpha"));
        assertTrue(snapshot.contains("Persist zeta"));
        java.util.List<String> names =
                new java.util.ArrayList<>(snapshot.names());
        java.util.List<String> sorted = new java.util.ArrayList<>(names);
        Collections.sort(sorted);
        assertEquals(sorted, names);

        assertThrows(IllegalArgumentException.class, () -> new VarSnapshot(
                Arrays.asList(
                        new StoredVar("Persist alpha", "double", "1.0"),
                        new StoredVar("Persist alpha", "double", "2.0"))));
    }
}
