package com.rmsftc.utils.health;

import com.rmsftc.utils.logger.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HealthFaultRegistryTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    private static HealthFaultRegistry isolated(FakeClock clock) {
        return new HealthFaultRegistry(clock, false);
    }

    @Test
    void raiseClearLifecycleAndCounts() {
        FakeClock clock = new FakeClock();
        HealthFaultRegistry faults = isolated(clock);
        HealthFault raised = faults.raise("shooter-jam", "ball stuck");
        assertTrue(raised.isActive());
        assertEquals(1, raised.getCount());
        assertEquals(FaultSeverity.WARNING, raised.getSeverity());

        clock.advanceSeconds(2);
        faults.raise("shooter-jam", "still stuck");
        assertEquals(2, faults.count("shooter-jam"));
        assertEquals(2, faults.totalRaises());
        assertEquals(2.0, faults.getFault("shooter-jam")
                .activeSeconds(clock.nanos()), 0.001);

        assertTrue(faults.clear("shooter-jam"));
        assertFalse(faults.isActive("shooter-jam"));
        assertFalse(faults.clear("shooter-jam"));
        assertFalse(faults.clear("never-raised"));
        assertEquals(0, faults.activeCount());
        assertEquals(HealthStatus.PASS, faults.effectiveStatus());
        assertNull(faults.worstActiveSeverity());
    }

    @Test
    void definitionsSupplySeveritySourceAndDescription() {
        HealthFaultRegistry faults = isolated(new FakeClock());
        faults.register(FaultDefinition.of("shooter-jam", FaultSeverity.CRITICAL,
                "shooter", "Ball stuck at the ramp"));
        HealthFault fault = faults.raise("shooter-jam");
        assertEquals(FaultSeverity.CRITICAL, fault.getSeverity());
        assertEquals("shooter", fault.getSource());
        assertEquals("Ball stuck at the ramp", fault.getDescription());
        assertTrue(faults.hasCriticalFault());
        assertEquals(HealthStatus.FAIL, faults.effectiveStatus());
        assertTrue(fault.line().contains("CRITICAL shooter-jam x1"), fault.line());

        // Explicit severity at the raise site wins over the definition.
        faults.raise("shooter-jam", FaultSeverity.WARNING, "downgraded");
        assertEquals(FaultSeverity.WARNING, faults.getFault("shooter-jam").getSeverity());
        assertEquals(HealthStatus.WARN, faults.effectiveStatus());
    }

    @Test
    void acknowledgeDowngradesEffectiveStatusButKeepsListing() {
        HealthFaultRegistry faults = isolated(new FakeClock());
        faults.raiseCritical("shooter-jam", "stuck");
        faults.raiseWarning("camera-lost", "no frames");
        assertEquals(HealthStatus.FAIL, faults.effectiveStatus());

        assertTrue(faults.acknowledge("shooter-jam"));
        assertFalse(faults.acknowledge("shooter-jam"));
        assertEquals(HealthStatus.WARN, faults.effectiveStatus());
        assertEquals(2, faults.activeCount());
        assertTrue(faults.summary().contains("(ack)"), faults.summary());

        assertEquals(1, faults.acknowledgeAll());
        assertEquals(HealthStatus.WARN, faults.effectiveStatus());

        // Clearing and re-raising resets acknowledgement.
        faults.clear("shooter-jam");
        faults.raiseCritical("shooter-jam", "stuck again");
        assertFalse(faults.getFault("shooter-jam").isAcknowledged());
        assertEquals(HealthStatus.FAIL, faults.effectiveStatus());
    }

    @Test
    void summaryNamesActiveFaultsWorstFirst() {
        HealthFaultRegistry faults = isolated(new FakeClock());
        assertTrue(faults.summary().contains("none active"), faults.summary());
        faults.raiseWarning("camera-lost", null);
        faults.raiseCritical("shooter-jam", null);
        faults.raiseCritical("shooter-jam", null);
        String summary = faults.summary();
        assertTrue(summary.startsWith("Faults: 2 active: CRITICAL shooter-jam x2"),
                summary);
        assertTrue(summary.contains("WARNING camera-lost x1"), summary);
        assertTrue(summary.contains("(3 raised total)"), summary);
        assertEquals("shooter-jam", faults.activeFaults().get(0).getCode());
        assertEquals(1, faults.activeCount(FaultSeverity.WARNING));
    }

    @Test
    void listenersHearTransitionsAndFailuresAreIsolated() {
        HealthFaultRegistry faults = isolated(new FakeClock());
        List<FaultEvent.Type> heard = new ArrayList<>();
        faults.addListener(event -> {
            throw new RuntimeException("listener bug");
        });
        faults.addListener(event -> heard.add(event.getType()));

        faults.raise("jam", "x");
        faults.raise("jam", "x again");
        faults.acknowledge("jam");
        faults.clear("jam");

        assertEquals(java.util.Arrays.asList(
                FaultEvent.Type.RAISED,
                FaultEvent.Type.REPEATED,
                FaultEvent.Type.ACKNOWLEDGED,
                FaultEvent.Type.CLEARED), heard);
        assertEquals(4, faults.getListenerFailureCount());
        assertEquals(4, faults.history().size());
        assertEquals(2, faults.history(2).size());
        assertEquals(FaultEvent.Type.CLEARED, faults.history(1).get(0).getType());
    }

    @Test
    void historyIsBounded() {
        HealthFaultRegistry faults = isolated(new FakeClock());
        for (int i = 0; i < HealthFaultRegistry.HISTORY_CAPACITY + 50; i++) {
            faults.raise("jam", null);
            faults.clear("jam");
        }
        assertEquals(HealthFaultRegistry.HISTORY_CAPACITY, faults.history().size());
    }

    @Test
    void clearAllAndClearSource() {
        HealthFaultRegistry faults = isolated(new FakeClock());
        faults.register(FaultDefinition.of("jam", FaultSeverity.CRITICAL, "intake", ""));
        faults.register(FaultDefinition.of("slip", FaultSeverity.WARNING, "intake", ""));
        faults.register(FaultDefinition.of("lost", FaultSeverity.WARNING, "camera", ""));
        faults.raise("jam");
        faults.raise("slip");
        faults.raise("lost");
        assertEquals(2, faults.clearSource("intake"));
        assertEquals(1, faults.activeCount());
        assertEquals(1, faults.clearAll());
        assertEquals(0, faults.activeCount());
    }

    @Test
    void mirroringKeepsLoggerFaultsInStep() {
        HealthFaultRegistry faults = new HealthFaultRegistry(new FakeClock(), true);
        faults.raiseCritical("shooter-jam", "stuck");
        assertTrue(Logger.faults().isActive("shooter-jam"));
        assertEquals(1, Logger.faults().count("shooter-jam"));
        faults.clear("shooter-jam");
        assertFalse(Logger.faults().isActive("shooter-jam"));

        faults.raise("camera-lost", null);
        faults.reset();
        assertFalse(Logger.faults().isActive("camera-lost"));
        assertEquals(0, faults.totalRaises());
        assertNull(faults.getFault("camera-lost"));
    }

    @Test
    void isolatedRegistryLeavesLoggerFaultsAlone() {
        HealthFaultRegistry faults = isolated(new FakeClock());
        faults.raiseCritical("shooter-jam", "stuck");
        assertFalse(Logger.faults().isActive("shooter-jam"));
        assertNotNull(faults.getFault("shooter-jam"));
    }

    @Test
    void blankCodesRejected() {
        HealthFaultRegistry faults = isolated(new FakeClock());
        assertThrows(IllegalArgumentException.class, () -> faults.raise("  ", null));
        assertThrows(IllegalArgumentException.class,
                () -> FaultDefinition.of("", FaultSeverity.WARNING));
    }
}
