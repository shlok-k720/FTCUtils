package com.rmsftc.utils.config.vars.kt

import com.rmsftc.utils.config.vars.MatchLockException
import com.rmsftc.utils.config.vars.Var
import com.rmsftc.utils.config.vars.VarChangeSource
import com.rmsftc.utils.config.vars.Variables
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VarsExtensionsTest {

    @AfterEach
    fun resetGlobals() {
        Variables.unlockAfterMatch("test-cleanup")
        Variables.setStorage(null)
        Variables.setAutoSave(false)
        Variables.setTimeMillisSupplier(null)
        Variables.setHistoryLimit(100)
    }

    @Test
    fun dashboardAndSimulationSetsAreAttributed() {
        val speed: DoubleVar = DoubleVar("Kt speed", 0.8)
        assertNull(speed.lastChange)
        assertTrue(speed.changeHistory.isEmpty())

        speed.setFromDashboard(0.6, actor = "shlok")
        speed.setInSimulation(0.7)

        assertEquals(2, speed.changeHistory.size)
        assertEquals("shlok", speed.changeHistory[0].actor)
        assertEquals(VarChangeSource.DASHBOARD, speed.changeHistory[0].source)
        assertEquals(0.8, speed.changeHistory[0].oldValue)
        assertEquals("ftcsim", speed.lastChange!!.actor)
        assertEquals(VarChangeSource.SIMULATION, speed.lastChange!!.source)
    }

    @Test
    fun withProvenanceAttributesPlainSets() {
        val gain = Var<Double>("Kt gain", 0.1)
        withProvenance("dashboard-user", VarChangeSource.DASHBOARD) {
            gain.set(0.2)
        }
        assertEquals("dashboard-user", gain.lastChange!!.actor)
        assertEquals(VarChangeSource.DASHBOARD, gain.lastChange!!.source)
    }

    @Test
    fun withMatchLockBlocksSetsAndUnlocksAfter() {
        val speed: DoubleVar = DoubleVar("Kt lock", 0.8)
        assertFalse(isMatchLocked)
        assertNull(matchLock)

        val result = withMatchLock(actor = "opmode", reason = "match") {
            assertTrue(isMatchLocked)
            assertEquals("opmode", matchLock!!.actor)
            assertThrows(MatchLockException::class.java) { speed.set(0.6) }
            withMatchLock(actor = "nested") {
                assertThrows(MatchLockException::class.java) { speed.set(0.6) }
            }
            // Nested scope ending must not unlock the outer match.
            assertTrue(isMatchLocked)
            "done"
        }

        assertEquals("done", result)
        assertFalse(isMatchLocked)
        speed.set(0.6)
        assertEquals(0.6, speed.get())
    }

    @Test
    fun lockAndUnlockFunctions() {
        lockForMatch(actor = "opmode", reason = "match")
        assertTrue(isMatchLocked)
        assertTrue(unlockAfterMatch(actor = "opmode"))
        assertFalse(isMatchLocked)
        assertFalse(unlockAfterMatch())
    }

    @Test
    fun inMemoryStorageSeedsLoadsAndSaves() {
        val speed: DoubleVar = DoubleVar("Kt persist", 0.8)
        val storage = inMemoryVarStorage()
        storage.seed("Kt persist", 0.25, "ftcsim")

        val loaded = storage.loadVariables(actor = "sim-boot")
        assertTrue(loaded.appliedNames.contains("Kt persist"))
        assertEquals(0.25, speed.get())
        assertEquals(VarChangeSource.PERSISTENCE, speed.lastChange!!.source)
        assertEquals("sim-boot", speed.lastChange!!.actor)

        speed.setFromDashboard(0.5, actor = "shlok")
        val saved = storage.saveVariables()
        assertEquals("0.5", saved.get("Kt persist")!!.encodedValue)
        assertEquals(saved, storage.peek())
    }
}
