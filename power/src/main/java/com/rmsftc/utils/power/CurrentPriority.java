package com.rmsftc.utils.power;

/**
 * How badly a mechanism needs its current when the budget runs out.
 * {@link CurrentBudget} fills higher tiers first; within a tier the
 * remaining current is split in proportion to what each consumer
 * asked for. {@link #SHEDDABLE} consumers only get what is left
 * after everyone else is fully fed — the first thing cut in a
 * brownout.
 */
public enum CurrentPriority {
    /** Must run: drivebase during a match, a held lift. Filled first. */
    CRITICAL,
    /** Important: shooter, intake while scoring. */
    HIGH,
    /** Ordinary mechanisms. The default. */
    NORMAL,
    /** Nice to have: gets current only after the tiers above. */
    LOW,
    /** Cut first: decorative LEDs, a second intake, pre-spinning. */
    SHEDDABLE
}
