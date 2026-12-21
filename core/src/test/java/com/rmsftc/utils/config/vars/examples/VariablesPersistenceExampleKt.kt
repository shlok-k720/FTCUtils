package com.rmsftc.utils.config.vars.examples

import com.rmsftc.utils.config.vars.Variables
import com.rmsftc.utils.config.vars.kt.DoubleVar
import com.rmsftc.utils.config.vars.kt.fileVarStorage
import com.rmsftc.utils.config.vars.kt.inMemoryVarStorage
import com.rmsftc.utils.config.vars.kt.lastChange
import com.rmsftc.utils.config.vars.kt.setFromDashboard
import com.rmsftc.utils.config.vars.kt.withMatchLock

/**
 * Variables persistence, provenance, and the match lock, in Kotlin.
 * Compile-checked by the test build; not run as a test.
 *
 * The storage swap is the whole robot/sim difference: a file on the
 * robot, in-memory (seeded) in ftcsim. Everything else — load at boot,
 * attributed dashboard tuning, auto-save, locking for the match — is
 * identical.
 */
class VariablesPersistenceExampleKt {

    // Named vars register themselves and persist by name.
    private val maxSpeed: DoubleVar = DoubleVar("Max speed", 0.8)
    private val shooterKP: DoubleVar = DoubleVar("Shooter kP", 0.1)

    /** Call once at OpMode init, before anything reads the vars. */
    fun init(sim: Boolean) {
        val storage = if (sim) {
            inMemoryVarStorage().apply { seed("Max speed", 0.6, "ftcsim") }
        } else {
            fileVarStorage("/sdcard/FIRST/variables.txt")
        }
        Variables.setStorage(storage)
        Variables.setAutoSave(true) // tuning survives a restart
        Variables.load("boot") // stored values + history, if any
    }

    /** A dashboard tuning write, attributed to whoever made it. */
    fun onDashboardTune(newMaxSpeed: Double, who: String) {
        maxSpeed.setFromDashboard(newMaxSpeed, actor = who)
        // Auto-save already persisted it; no explicit save needed.
    }

    /** Who changed max speed last, and from what to what? */
    fun lastMaxSpeedChange(): String {
        val change = maxSpeed.lastChange ?: return "never changed"
        return "${change.actor} via ${change.source}: " +
            "${change.oldValue} -> ${change.newValue}"
    }

    /** Run the match with tuning frozen: every set inside throws. */
    fun runMatch() {
        withMatchLock(actor = "opmode", reason = "match") {
            val speed = maxSpeed.get() // reads are fine
            val gain = shooterKP.get()
            println("match at max speed $speed, kP $gain")
            // maxSpeed.set(0.5) here would throw MatchLockException.
        }
        // Unlocked again: dashboard tuning works.
    }
}

fun main() {
    val example = VariablesPersistenceExampleKt()
    example.init(sim = true)
    example.onDashboardTune(0.7, who = "shlok")
    println(example.lastMaxSpeedChange())
    example.runMatch()
}
