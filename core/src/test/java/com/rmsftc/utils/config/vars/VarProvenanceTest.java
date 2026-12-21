package com.rmsftc.utils.config.vars;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VarProvenanceTest {

    @AfterEach
    void resetGlobals() {
        Variables.unlockAfterMatch("test-cleanup");
        Variables.setStorage(null);
        Variables.setAutoSave(false);
        Variables.setTimeMillisSupplier(null);
        Variables.setHistoryLimit(100);
    }

    @Test
    void explicitSetRecordsWhoWhenOldNewAndSource() {
        AtomicLong clock = new AtomicLong(1_000L);
        Variables.setTimeMillisSupplier(clock::get);
        Var<Double> var = new Var<>("Prov speed", 0.8);
        assertNull(var.getLastChange());
        assertTrue(var.getHistory().isEmpty());

        var.set(0.6, "shlok", VarChangeSource.DASHBOARD);
        clock.set(2_000L);
        var.set(0.7, "auto", VarChangeSource.CODE);

        List<VarChange<Double>> history = var.getHistory();
        assertEquals(2, history.size());
        VarChange<Double> first = history.get(0);
        assertEquals("Prov speed", first.getVarName());
        assertEquals(0.8, first.getOldValue());
        assertEquals(0.6, first.getNewValue());
        assertEquals("shlok", first.getActor());
        assertEquals(1_000L, first.getTimestampMillis());
        assertEquals(VarChangeSource.DASHBOARD, first.getSource());
        assertEquals(0.6, history.get(1).getOldValue());
        assertEquals(0.7, history.get(1).getNewValue());
        assertEquals(2_000L, var.getLastChange().getTimestampMillis());
    }

    @Test
    void plainSetIsUnknownCodeAndBlankActorNormalizes() {
        Var<Double> var = new Var<>("Prov plain", 1.0);
        var.set(2.0);
        var.set(3.0, "  ", null);

        assertEquals("unknown", var.getHistory().get(0).getActor());
        assertEquals(VarChangeSource.CODE, var.getHistory().get(0).getSource());
        assertEquals("unknown", var.getHistory().get(1).getActor());
        assertEquals(VarChangeSource.UNKNOWN, var.getHistory().get(1).getSource());
    }

    @Test
    void provenanceScopeAttributesPlainSetsAndExplicitSetWins() {
        Var<Double> var = new Var<>("Prov scope", 1.0);
        Variables.runWithProvenance("dashboard-user", VarChangeSource.DASHBOARD, () -> {
            var.set(2.0);
            var.set(3.0, "someone-else", VarChangeSource.SIMULATION);
        });
        var.set(4.0);

        assertEquals("dashboard-user", var.getHistory().get(0).getActor());
        assertEquals(VarChangeSource.DASHBOARD, var.getHistory().get(0).getSource());
        assertEquals("someone-else", var.getHistory().get(1).getActor());
        assertEquals(VarChangeSource.SIMULATION, var.getHistory().get(1).getSource());
        assertEquals("unknown", var.getHistory().get(2).getActor());
    }

    @Test
    void providerDelegationInheritsAttribution() {
        Var<Double> backing = new Var<>(1.0);
        Var<Double> alias = new Var<Double>("Prov alias", backing);
        alias.set(2.0, "shlok", VarChangeSource.DASHBOARD);

        assertEquals("shlok", alias.getLastChange().getActor());
        assertEquals("shlok", backing.getLastChange().getActor());
        assertEquals(VarChangeSource.DASHBOARD, backing.getLastChange().getSource());
        assertEquals(1.0, backing.getLastChange().getOldValue());
        assertEquals(2.0, backing.getLastChange().getNewValue());
    }

    @Test
    void sameValueAndRejectedSetsRecordNothing() {
        Var<Double> var = new Var<>("Prov rejected", 0.5, Validator.inRange(0.0, 1.0));
        var.set(0.5, "shlok", VarChangeSource.DASHBOARD);
        assertTrue(var.getHistory().isEmpty());

        assertThrows(IllegalArgumentException.class,
                () -> var.set(2.0, "shlok", VarChangeSource.DASHBOARD));
        assertTrue(var.getHistory().isEmpty());

        var.makeFinal();
        assertThrows(IllegalStateException.class, () -> var.set(0.6));
        assertTrue(var.getHistory().isEmpty());
        var.makeMutable();
    }

    @Test
    void modifierApplyAndRevertAreAttributed() {
        Var<Double> var = new Var<>("Prov modifier", 0.8);
        Modifier<Double> modifier = var.at(0.4);
        modifier.apply();
        modifier.revert("driver");

        assertEquals(2, var.getHistory().size());
        assertEquals("modifier", var.getHistory().get(0).getActor());
        assertEquals(VarChangeSource.MODIFIER, var.getHistory().get(0).getSource());
        assertEquals(0.8, var.getHistory().get(0).getOldValue());
        assertEquals(0.4, var.getHistory().get(0).getNewValue());
        assertEquals("driver", var.getHistory().get(1).getActor());
        assertEquals(0.4, var.getHistory().get(1).getOldValue());
        assertEquals(0.8, var.getHistory().get(1).getNewValue());
    }

    @Test
    void historyIsAnUnmodifiableCopyAndCanBeCleared() {
        Var<Double> var = new Var<>("Prov copy", 1.0);
        var.set(2.0);
        List<VarChange<Double>> copy = var.getHistory();
        assertThrows(UnsupportedOperationException.class, copy::clear);

        var.set(3.0);
        assertEquals(1, copy.size());
        assertEquals(2, var.getHistory().size());

        var.clearHistory();
        assertTrue(var.getHistory().isEmpty());
        assertNull(var.getLastChange());
        assertEquals(3.0, var.get());
    }

    @Test
    void historyLimitCapsAndTrims() {
        Variables.setHistoryLimit(2);
        Var<Double> var = new Var<>("Prov cap", 0.0);
        var.set(1.0);
        var.set(2.0);
        var.set(3.0);
        assertEquals(2, var.getHistory().size());
        assertEquals(1.0, var.getHistory().get(0).getOldValue());
        assertEquals(3.0, var.getLastChange().getNewValue());

        Variables.setHistoryLimit(1);
        assertEquals(1, var.getHistory().size());

        Variables.setHistoryLimit(0);
        var.set(4.0);
        assertTrue(var.getHistory().isEmpty());

        assertThrows(IllegalArgumentException.class,
                () -> Variables.setHistoryLimit(-1));
    }
}
