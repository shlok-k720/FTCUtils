package com.rmsftc.utils.logger

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KotlinLoggerTest {

    enum class ModuleType : LogType {
        CMD1, TREES;

        override fun label(): String = name
    }

    @AfterEach
    fun tearDown() {
        Logger.reset()
    }

    @Test
    fun typedExtensionsAndLazyLambdas() {
        val events = mutableListOf<String>()
        Logger.attachSink { type, level, caption, data ->
            events.add("${type.label()}/$level $caption: $data")
        }

        var built = false
        ModuleType.CMD1.debug("Scheduler") { built = true; "hidden tick" }
        assertFalse(built, "lazy lambda not run while type disabled")

        Logger.enableType(ModuleType.CMD1)
        ModuleType.CMD1.debug("Scheduler") { built = true; "tick" }
        assertTrue(built)
        ModuleType.TREES.warn("Vision", "tag lost")
        logInfo("Robot") { "ready" }
        logError("Robot") { "failed" }

        assertEquals(
            listOf(
                "CMD1/DEBUG Scheduler: tick",
                "TREES/WARN Vision: tag lost",
                "UTILITY/INFO Robot: ready",
                "UTILITY/ERROR Robot: failed"
            ),
            events
        )
    }

    @Test
    fun kotlinThrottleAndValues() {
        val events = mutableListOf<String>()
        Logger.attachLogger { _, data, _ -> events.add(data) }
        val values = mutableListOf<String>()
        Logger.attachValueSink { type, name, value, _ ->
            values.add("${type.label()} $name=$value")
        }

        assertTrue(ModuleType.CMD1.logEvery(LogLevel.WARN, "k", 60_000, "c") { "first" })
        assertFalse(ModuleType.CMD1.logEvery(LogLevel.WARN, "k", 60_000, "c") { "second" })
        logValue("shooterRpm", 3120.0)
        ModuleType.CMD1.logValue("loopMs", 4.0) // type disabled: dropped

        assertEquals(listOf("first"), events)
        assertEquals(listOf("UTILITY shooterRpm=3120.0"), values)
    }

    @Test
    fun kotlinFaultsAndSession() {
        Logger.faults().raise("shooter-jam", "ball stuck")
        assertTrue(Logger.faults().isActive("shooter-jam"))
        assertTrue(Logger.faults().summary().contains("shooter-jam x1"))
        Logger.faults().clear("shooter-jam")

        val session = LogSession.builder("RedAuto")
            .batteryVoltage(13.0)
            .version("app", "1.0")
            .build()
        assertTrue(session.fileName().endsWith("_RedAuto.log"))
        assertTrue(session.headerLines().any { it == "# version.app: 1.0" })
    }
}
