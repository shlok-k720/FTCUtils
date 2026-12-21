package com.rmsftc.utils.power;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BrownoutDetectorTest {

    /** No smoothing, instant confirm/recovery: state follows voltage. */
    private static BrownoutConfig rawConfig() {
        return BrownoutConfig.builder()
                .warnVoltage(11.5)
                .criticalVoltage(10.5)
                .recoveryHysteresisVolts(0.4)
                .confirmSamples(1)
                .recoverySamples(1)
                .smoothingAlpha(1.0)
                .build();
    }

    private static BrownoutDetector detector(FakeClock clock) {
        return new BrownoutDetector(rawConfig(), clock, null);
    }

    @Test
    void healthyVoltageStaysNormal() {
        BrownoutDetector d = detector(new FakeClock());
        assertEquals(BrownoutState.NORMAL, d.update(13.0));
        assertEquals(BrownoutState.NORMAL, d.update(12.0));
        assertEquals(1.0, d.derateFactor(), 1e-9);
        assertFalse(d.isBrownout());
        assertEquals(12.0, d.getMinVoltage(), 1e-9);
        assertEquals(13.0, d.getMaxVoltage(), 1e-9);
        assertEquals(12.5, d.getMeanVoltage(), 1e-9);
    }

    @Test
    void warningThenCriticalWithDerates() {
        BrownoutDetector d = detector(new FakeClock());
        d.update(13.0);
        assertEquals(BrownoutState.WARNING, d.update(11.2));
        assertEquals(0.75, d.derateFactor(), 1e-9);
        assertTrue(d.isBrownout());
        assertEquals(BrownoutState.CRITICAL, d.update(10.2));
        assertEquals(0.45, d.derateFactor(), 1e-9);
        assertEquals(1, d.getBrownoutEpisodeCount());
        assertEquals(2, d.getTransitionCount());
    }

    @Test
    void collapseJumpsStraightToCritical() {
        BrownoutDetector d = detector(new FakeClock());
        d.update(13.0);
        assertEquals(BrownoutState.CRITICAL, d.update(9.8));
        assertEquals(BrownoutState.NORMAL,
                d.getLastEvent().getFromState());
    }

    @Test
    void recoveryIsStepwiseWithHysteresis() {
        BrownoutDetector d = detector(new FakeClock());
        d.update(13.0);
        d.update(10.0); // CRITICAL
        // Above critical but inside hysteresis band: stays critical.
        assertEquals(BrownoutState.CRITICAL, d.update(10.7));
        // Clears critical + hysteresis: steps to WARNING, not NORMAL,
        // even though 11.0 is below warn anyway...
        assertEquals(BrownoutState.WARNING, d.update(11.0));
        // ...and a jump to healthy from WARNING recovers fully only
        // past warn + hysteresis.
        assertEquals(BrownoutState.WARNING, d.update(11.7));
        assertEquals(BrownoutState.NORMAL, d.update(12.0));
    }

    @Test
    void confirmationSamplesIgnoreSpikes() {
        BrownoutConfig config = BrownoutConfig.builder()
                .confirmSamples(3)
                .recoverySamples(2)
                .smoothingAlpha(1.0)
                .build();
        BrownoutDetector d = new BrownoutDetector(
                config, new FakeClock(), null);
        d.update(13.0);
        assertEquals(BrownoutState.NORMAL, d.update(11.0));
        assertEquals(BrownoutState.NORMAL, d.update(11.0));
        assertEquals(BrownoutState.NORMAL, d.update(13.0)); // spike over
        d.update(11.0);
        d.update(11.0);
        assertEquals(BrownoutState.WARNING, d.update(11.0));
        // Recovery also needs its samples.
        assertEquals(BrownoutState.WARNING, d.update(13.0));
        assertEquals(BrownoutState.NORMAL, d.update(13.0));
    }

    @Test
    void smoothingDelaysThresholdCrossing() {
        BrownoutConfig config = BrownoutConfig.builder()
                .confirmSamples(1)
                .smoothingAlpha(0.2)
                .build();
        BrownoutDetector d = new BrownoutDetector(
                config, new FakeClock(), null);
        d.update(13.0);
        // One deep sample barely moves the smoothed trace.
        assertEquals(BrownoutState.NORMAL, d.update(10.0));
        assertTrue(d.getSmoothedVoltage() > 12.0);
        for (int i = 0; i < 20; i++) {
            d.update(10.0);
        }
        assertEquals(BrownoutState.CRITICAL, d.getState());
    }

    @Test
    void invalidSamplesAreCountedAndIgnored() {
        BrownoutDetector d = detector(new FakeClock());
        d.update(13.0);
        assertEquals(BrownoutState.NORMAL, d.update(0.0));
        assertEquals(BrownoutState.NORMAL, d.update(Double.NaN));
        assertEquals(BrownoutState.NORMAL, d.update(99.0));
        assertEquals(3, d.getInvalidSampleCount());
        assertEquals(1, d.getSampleCount());
        assertEquals(13.0, d.getVoltage(), 1e-9);
    }

    @Test
    void listenersSeeTransitionsAndThrowingOnesAreIsolated() {
        BrownoutDetector d = detector(new FakeClock());
        List<BrownoutEvent> events = new ArrayList<>();
        d.addListener(event -> { throw new RuntimeException("boom"); });
        d.addListener(events::add);
        d.update(13.0);
        d.update(11.0);
        d.update(13.0);
        assertEquals(2, events.size());
        assertTrue(events.get(0).isWorsening());
        assertFalse(events.get(1).isWorsening());
        assertEquals(2, d.getHistory().size());
    }

    @Test
    void sagRateAndTimeInState() {
        FakeClock clock = new FakeClock();
        BrownoutDetector d = detector(clock);
        d.update(13.0);
        clock.advanceSeconds(0.5);
        d.update(12.0); // fell 1V in 0.5s (alpha=1)
        assertEquals(2.0, d.getSagRateVoltsPerSecond(), 1e-9);
        assertEquals(2.0, d.getMaxSagRateVoltsPerSecond(), 1e-9);
        d.update(11.0); // WARNING, same instant
        clock.advanceSeconds(2.0);
        d.update(11.0);
        assertEquals(2.0, d.secondsInState(BrownoutState.WARNING), 1e-9);
        assertTrue(d.secondsInState(BrownoutState.NORMAL) >= 0.5);
    }

    @Test
    void supplierFormAndMissingSupplier() {
        AtomicReference<Double> voltage = new AtomicReference<>(13.0);
        BrownoutDetector d = new BrownoutDetector(
                rawConfig(), new FakeClock(), voltage::get);
        assertEquals(BrownoutState.NORMAL, d.update());
        voltage.set(10.0);
        assertEquals(BrownoutState.CRITICAL, d.update());

        BrownoutDetector noSupplier = detector(new FakeClock());
        assertThrows(IllegalStateException.class, noSupplier::update);
    }

    @Test
    void resetClearsEverything() {
        BrownoutDetector d = detector(new FakeClock());
        d.update(10.0);
        d.reset();
        assertEquals(BrownoutState.NORMAL, d.getState());
        assertEquals(0, d.getSampleCount());
        assertTrue(Double.isNaN(d.getVoltage()));
        assertTrue(d.getHistory().isEmpty());
        assertTrue(d.summary().contains("no samples"));
    }

    @Test
    void configValidation() {
        assertThrows(IllegalArgumentException.class, () ->
                BrownoutConfig.builder()
                        .warnVoltage(10.0).criticalVoltage(11.0).build());
        assertThrows(IllegalArgumentException.class, () ->
                BrownoutConfig.builder().smoothingAlpha(0).build());
        assertThrows(IllegalArgumentException.class, () ->
                BrownoutConfig.builder().confirmSamples(0).build());
        assertThrows(IllegalArgumentException.class, () ->
                BrownoutConfig.builder()
                        .warnDerateFactor(0.3)
                        .criticalDerateFactor(0.9).build());
    }
}
