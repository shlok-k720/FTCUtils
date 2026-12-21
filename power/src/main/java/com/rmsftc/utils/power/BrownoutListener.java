package com.rmsftc.utils.power;

/**
 * Called on every brownout state transition. Runs on whatever
 * thread called {@link BrownoutDetector#update(double)} (usually
 * the OpMode loop) — keep it quick. A throwing listener is isolated:
 * it is logged and the remaining listeners still run.
 */
@FunctionalInterface
public interface BrownoutListener {
    void onTransition(BrownoutEvent event);
}
