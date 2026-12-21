package com.rmsftc.utils.health;

/**
 * Receives {@link FaultEvent}s from a {@link HealthFaultRegistry} —
 * buzz a gamepad on a critical fault, flash the LEDs, count faults
 * per match. Listeners run on the thread that raised/cleared the
 * fault, outside the registry lock; a throwing listener is isolated
 * (logged, counted in {@code getListenerFailureCount()}) and never
 * breaks the raise site or the other listeners. Keep them quick.
 */
@FunctionalInterface
public interface FaultListener {
    void onFaultEvent(FaultEvent event);
}
