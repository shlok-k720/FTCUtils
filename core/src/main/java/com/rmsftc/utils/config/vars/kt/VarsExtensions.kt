package com.rmsftc.utils.config.vars.kt

import com.rmsftc.utils.config.vars.FileVarStorage
import com.rmsftc.utils.config.vars.InMemoryVarStorage
import com.rmsftc.utils.config.vars.MatchLock
import com.rmsftc.utils.config.vars.Var
import com.rmsftc.utils.config.vars.VarChange
import com.rmsftc.utils.config.vars.VarChangeSource
import com.rmsftc.utils.config.vars.VarLoadResult
import com.rmsftc.utils.config.vars.VarSnapshot
import com.rmsftc.utils.config.vars.VarStorage
import com.rmsftc.utils.config.vars.Variables

/**
 * Kotlin surface for variable persistence, provenance, and the match
 * lock. The Java API on [Var] / [Variables] is the same underneath;
 * these are the spellings Kotlin code wants.
 */

/** Provenance for this var, oldest first. See [Var.getHistory]. */
public val <T> Var<T>.changeHistory: List<VarChange<T>>
    get() = getHistory()

/** The most recent recorded change, or null when there is none. */
public val <T> Var<T>.lastChange: VarChange<T>?
    get() = getLastChange()

/** Sets the value as dashboard tuning by [actor]. */
public fun <T> Var<T>.setFromDashboard(value: T, actor: String = "dashboard") {
    set(value, actor, VarChangeSource.DASHBOARD)
}

/** Sets the value as simulation (for example ftcsim) by [actor]. */
public fun <T> Var<T>.setInSimulation(value: T, actor: String = "ftcsim") {
    set(value, actor, VarChangeSource.SIMULATION)
}

/**
 * Runs [block] with every plain `set` inside attributed to [actor] /
 * [source] in provenance history.
 */
public inline fun <T> withProvenance(
    actor: String,
    source: VarChangeSource,
    crossinline block: () -> T,
): T = Variables.callWithProvenance(actor, source) { block() }

/** Whether the variables are currently locked for a match. */
public val isMatchLocked: Boolean
    get() = Variables.isMatchLocked()

/** The match lock in effect, or null when unlocked. */
public val matchLock: MatchLock?
    get() = Variables.getMatchLock()

/** Locks every variable for a match. See [Variables.lockForMatch]. */
public fun lockForMatch(actor: String = "match", reason: String? = null): MatchLock =
    Variables.lockForMatch(actor, reason)

/** Unlocks the variables after a match. */
public fun unlockAfterMatch(actor: String = "match"): Boolean =
    Variables.unlockAfterMatch(actor)

/**
 * Runs [block] with the variables locked for a match: every `set`
 * inside throws. Unlocks afterwards only if this call engaged the
 * lock, so nested scopes cannot unlock someone else's match.
 */
public inline fun <T> withMatchLock(
    actor: String = "match",
    reason: String? = null,
    crossinline block: () -> T,
): T = Variables.acquireMatchLock(actor, reason).use { block() }

/** In-memory storage for ftcsim/tests, optionally pre-seeded. */
public fun inMemoryVarStorage(snapshot: VarSnapshot? = null): InMemoryVarStorage =
    InMemoryVarStorage(snapshot)

/** File storage for the robot. */
public fun fileVarStorage(path: String): FileVarStorage = FileVarStorage(path)

/** Snapshots the named vars into this storage. */
public fun VarStorage.saveVariables(): VarSnapshot = Variables.saveTo(this)

/** Loads and restores the snapshot in this storage. */
public fun VarStorage.loadVariables(actor: String = "persistence"): VarLoadResult =
    Variables.loadFrom(this, actor)
