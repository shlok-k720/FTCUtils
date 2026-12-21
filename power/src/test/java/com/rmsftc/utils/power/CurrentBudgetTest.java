package com.rmsftc.utils.power;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CurrentBudgetTest {

    private static CurrentBudget budget(double amps) {
        return new CurrentBudget(amps, new FakeClock());
    }

    @Test
    void underBudgetGrantsEverything() {
        CurrentBudget b = budget(18);
        b.register(CurrentConsumer.of("drive", CurrentPriority.CRITICAL));
        b.register(CurrentConsumer.of("intake", CurrentPriority.NORMAL));
        Allocation a = b.request("drive", 8).request("intake", 4).allocate();
        assertFalse(a.isOverBudget());
        assertEquals(8, a.grantedFor("drive"), 1e-9);
        assertEquals(4, a.grantedFor("intake"), 1e-9);
        assertEquals(1.0, a.scaleFor("drive"), 1e-9);
        assertEquals(6, a.getHeadroomAmps(), 1e-9);
        assertTrue(a.shedConsumers().isEmpty());
    }

    @Test
    void higherPriorityFilledFirstSheddableCutFirst() {
        CurrentBudget b = budget(10);
        b.register(CurrentConsumer.of("drive", CurrentPriority.CRITICAL));
        b.register(CurrentConsumer.of("shooter", CurrentPriority.HIGH));
        b.register(CurrentConsumer.of("leds", CurrentPriority.SHEDDABLE));
        Allocation a = b.request("drive", 7)
                .request("shooter", 6)
                .request("leds", 2)
                .allocate();
        assertTrue(a.isOverBudget());
        assertEquals(7, a.grantedFor("drive"), 1e-9);
        assertEquals(3, a.grantedFor("shooter"), 1e-9);
        assertEquals(0, a.grantedFor("leds"), 1e-9);
        assertEquals(0.5, a.scaleFor("shooter"), 1e-9);
        assertEquals("leds", a.shedConsumers().get(0));
        assertEquals(10, a.getTotalGrantedAmps(), 1e-9);
    }

    @Test
    void sameTierSplitsProportionally() {
        CurrentBudget b = budget(9);
        b.register(CurrentConsumer.of("a", CurrentPriority.NORMAL));
        b.register(CurrentConsumer.of("b", CurrentPriority.NORMAL));
        Allocation a = b.request("a", 6).request("b", 12).allocate();
        assertEquals(3, a.grantedFor("a"), 1e-9);
        assertEquals(6, a.grantedFor("b"), 1e-9);
        assertEquals(0.5, a.scaleFor("a"), 1e-9);
        assertEquals(0.5, a.scaleFor("b"), 1e-9);
    }

    @Test
    void capsAndFloorsAreRespected() {
        CurrentBudget b = budget(10);
        b.register(CurrentConsumer.builder("drive")
                .priority(CurrentPriority.CRITICAL).maxAmps(6).build());
        b.register(CurrentConsumer.builder("lift")
                .priority(CurrentPriority.LOW).minAmps(2).build());
        b.register(CurrentConsumer.of("intake", CurrentPriority.NORMAL));
        Allocation a = b.request("drive", 20)   // capped at 6
                .request("intake", 8)
                .request("lift", 4)
                .allocate();
        assertEquals(6, a.grantedFor("drive"), 1e-9);
        // Lift floor (2A) is granted before intake's tier sharing,
        // even though lift is LOW priority.
        assertEquals(2, a.grantedFor("lift"), 1e-9);
        assertEquals(2, a.grantedFor("intake"), 1e-9);
    }

    @Test
    void reserveAndDerateShrinkEffectiveBudget() {
        CurrentBudget b = budget(20);
        b.setReserveAmps(2);
        b.setDerateFactor(0.5);
        assertEquals(9, b.effectiveBudgetAmps(), 1e-9);
        b.register(CurrentConsumer.of("drive", CurrentPriority.CRITICAL));
        Allocation a = b.request("drive", 18).allocate();
        assertEquals(9, a.grantedFor("drive"), 1e-9);
        assertEquals(0.5, a.scaleFor("drive"), 1e-9);
        assertEquals(0.45, a.applyToPower("drive", 0.9), 1e-9);
        assertEquals(-0.45, a.applyToPower("drive", -0.9), 1e-9);
    }

    @Test
    void requestsAreStickyAndClearable() {
        CurrentBudget b = budget(10);
        b.register(CurrentConsumer.of("drive", CurrentPriority.NORMAL));
        b.request("drive", 5);
        assertEquals(5, b.allocate().grantedFor("drive"), 1e-9);
        assertEquals(5, b.allocate().grantedFor("drive"), 1e-9);
        b.clearRequests();
        assertEquals(0, b.allocate().grantedFor("drive"), 1e-9);
        assertEquals(1.0, b.getLastAllocation().scaleFor("drive"), 1e-9);
    }

    @Test
    void unknownConsumerHandling() {
        CurrentBudget b = budget(10);
        assertThrows(IllegalArgumentException.class,
                () -> b.request("nope", 1));
        Allocation a = b.allocate();
        // Unregistered mechanisms are not the budget's business.
        assertEquals(1.0, a.scaleFor("nope"), 1e-9);
        assertEquals(0, a.grantedFor("nope"), 1e-9);
    }

    @Test
    void duplicateRegistrationThrowsReplaceWorks() {
        CurrentBudget b = budget(10);
        b.register(CurrentConsumer.of("drive", CurrentPriority.NORMAL));
        assertThrows(IllegalArgumentException.class, () ->
                b.register(CurrentConsumer.of("drive",
                        CurrentPriority.HIGH)));
        b.registerOrReplace(
                CurrentConsumer.of("drive", CurrentPriority.HIGH));
        assertEquals(CurrentPriority.HIGH,
                b.getConsumers().get(0).getPriority());
        assertTrue(b.unregister("drive"));
        assertFalse(b.isRegistered("drive"));
    }

    @Test
    void estimateAmpsAndRequestPower() {
        assertEquals(4.8, CurrentBudget.estimateAmps(0.5, 9.6), 1e-9);
        assertEquals(9.6, CurrentBudget.estimateAmps(-2.0, 9.6), 1e-9);
        assertEquals(0, CurrentBudget.estimateAmps(Double.NaN, 9.6), 1e-9);
        CurrentBudget b = budget(20);
        b.register(CurrentConsumer.of("drive", CurrentPriority.NORMAL));
        b.requestPower("drive", 0.5, 9.6);
        assertEquals(4.8, b.getRequest("drive"), 1e-9);
    }

    @Test
    void statisticsTrackOverBudgetAndPeak() {
        CurrentBudget b = budget(10);
        b.register(CurrentConsumer.of("drive", CurrentPriority.NORMAL));
        b.request("drive", 5).allocate();
        b.request("drive", 15).allocate();
        assertEquals(2, b.getAllocationCount());
        assertEquals(1, b.getOverBudgetCount());
        assertEquals(15, b.getPeakRequestedAmps(), 1e-9);
        b.reset();
        assertEquals(0, b.getAllocationCount());
        assertEquals(0, b.getRequest("drive"), 1e-9);
    }

    @Test
    void validation() {
        assertThrows(IllegalArgumentException.class,
                () -> new CurrentBudget(0));
        CurrentBudget b = budget(10);
        assertThrows(IllegalArgumentException.class,
                () -> b.setDerateFactor(1.5));
        assertThrows(IllegalArgumentException.class,
                () -> b.setReserveAmps(-1));
        assertThrows(IllegalArgumentException.class, () ->
                CurrentConsumer.builder("x").minAmps(5).maxAmps(2).build());
    }
}
