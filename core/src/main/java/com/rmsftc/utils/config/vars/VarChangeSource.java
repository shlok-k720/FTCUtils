package com.rmsftc.utils.config.vars;

/**
 * Where a {@link Var} change came from. A typed label (not a free-form
 * string) so provenance history stays comparable across code, dashboard
 * tuning, persistence loads, and simulation. The free-form "who" half of
 * provenance is the actor string on {@link VarChange}.
 */
public enum VarChangeSource {
    /** Ordinary robot code calling {@link Var#set(Object)}. */
    CODE,
    /** A human tuning from a dashboard or similar UI. */
    DASHBOARD,
    /** A temporary {@link Modifier} override being applied or reverted. */
    MODIFIER,
    /** A value restored from storage (see {@link VarStorage}). */
    PERSISTENCE,
    /** Simulation code (for example ftcsim) driving the variable. */
    SIMULATION,
    /** Library housekeeping, for example garbage collection. */
    SYSTEM,
    /** Source not recorded. */
    UNKNOWN
}
