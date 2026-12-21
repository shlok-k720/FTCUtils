package com.rmsftc.utils.config.vars;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchLockTest {

    @AfterEach
    void resetGlobals() {
        Variables.unlockAfterMatch("test-cleanup");
        Variables.setStorage(null);
        Variables.setAutoSave(false);
        Variables.setTimeMillisSupplier(null);
        Variables.setHistoryLimit(100);
    }

    @Test
    void lockBlocksNamedUnnamedAndModifierSets() {
        Var<Double> named = new Var<>("Lock speed", 0.8);
        Var<Double> unnamed = new Var<>(0.1);
        Modifier<Double> modifier = named.at(0.4);

        Variables.lockForMatch("opmode", "match 12");
        assertTrue(Variables.isMatchLocked());

        MatchLockException thrown = assertThrows(MatchLockException.class,
                () -> named.set(0.6, "shlok", VarChangeSource.DASHBOARD));
        assertEquals("Lock speed", thrown.getVarName());
        assertEquals("opmode", thrown.getMatchLock().getActor());
        assertEquals("match 12", thrown.getMatchLock().getReason());
        // It is an IllegalStateException, like an immutable var.
        assertThrows(IllegalStateException.class, () -> unnamed.set(0.2));
        assertThrows(MatchLockException.class, modifier::apply);
        assertFalse(modifier.applied());

        assertEquals(0.8, named.get());
        assertEquals(0.1, unnamed.get());
        assertTrue(named.getHistory().isEmpty());

        assertTrue(Variables.unlockAfterMatch("opmode"));
        assertFalse(Variables.isMatchLocked());
        assertNull(Variables.getMatchLock());
        named.set(0.6);
        assertEquals(0.6, named.get());
        modifier.apply();
        assertEquals(0.4, named.get());
        modifier.revert();
        // Revert restores the value from when the modifier was created.
        assertEquals(0.8, named.get());
    }

    @Test
    void lockProvenanceAndDoubleLockKeepsTheFirst() {
        AtomicLong clock = new AtomicLong(5_000L);
        Variables.setTimeMillisSupplier(clock::get);

        MatchLock first = Variables.lockForMatch("opmode", "match");
        clock.set(9_000L);
        MatchLock second = Variables.lockForMatch("dashboard", "oops");

        assertEquals(first, second);
        assertEquals("opmode", Variables.getMatchLock().getActor());
        assertEquals(5_000L, Variables.getMatchLock().getLockedAtMillis());

        assertTrue(Variables.unlockAfterMatch());
        assertFalse(Variables.unlockAfterMatch());
    }

    @Test
    void scopeUnlocksOnlyWhenItOwnsTheLock() {
        Var<Double> var = new Var<>("Lock scope", 1.0);
        try (MatchLockScope outer = Variables.acquireMatchLock("opmode", "match")) {
            assertTrue(outer.isOwner());
            assertThrows(MatchLockException.class, () -> var.set(2.0));
            try (MatchLockScope inner = Variables.acquireMatchLock("dashboard")) {
                assertFalse(inner.isOwner());
            }
            // Inner scope closing must not unlock the outer match.
            assertTrue(Variables.isMatchLocked());
            assertThrows(MatchLockException.class, () -> var.set(2.0));
        }
        assertFalse(Variables.isMatchLocked());
        var.set(2.0);
        assertEquals(2.0, var.get());
    }

    @Test
    void savingIsAllowedWhileLockedButLoadingIsBlocked() throws Exception {
        Var<Double> var = new Var<>("Lock persist", 0.8);
        InMemoryVarStorage storage = new InMemoryVarStorage();
        Variables.setStorage(storage);

        Variables.lockForMatch("opmode");
        Variables.save();
        assertEquals("0.8", storage.peek().get("Lock persist").getEncodedValue());

        assertThrows(MatchLockException.class, Variables::load);
        // An empty restore sets nothing, so it is allowed.
        assertTrue(Variables.restore(VarSnapshot.empty()).isEmpty());

        Variables.unlockAfterMatch();
        var.set(0.5);
        VarLoadResult result = Variables.load();
        assertTrue(result.getAppliedNames().contains("Lock persist"));
        assertEquals(0.8, var.get());
    }

    @Test
    void garbageCollectionIsBlockedAndLeavesTheVarIntact() {
        Var<Double> var = new Var<>("Lock collect", 1.0);
        Modifier<Double> modifier = var.at(2.0);

        Variables.lockForMatch("opmode");
        assertThrows(MatchLockException.class, () -> Variables.finalizeVariable(var));
        assertEquals(1.0, var.get());
        assertTrue(var.isMutable());
        assertTrue(Variables.variables.contains(var));
        assertTrue(Variables.modifiers.contains(modifier));

        Variables.unlockAfterMatch();
        Variables.finalizeVariable(var);
        assertNull(var.get());
        assertFalse(Variables.variables.contains(var));
        assertFalse(Variables.modifiers.contains(modifier));
    }
}
