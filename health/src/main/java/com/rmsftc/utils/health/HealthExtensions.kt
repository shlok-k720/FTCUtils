package com.rmsftc.utils.health

import com.rmsftc.utils.Clock

/**
 * Kotlin surface for the health module: a builder DSL that reads like
 * the checklist it builds, plus trailing-lambda forms of the common
 * registrations.
 *
 * ```kotlin
 * val health = healthSystem {
 *     fault("shooter-jam", FaultSeverity.CRITICAL, "shooter", "Ball stuck at the ramp")
 *     preflight {
 *         batteryVoltage { voltage.voltage }
 *         booleanCheck("camera", failMessage = "not connected") { camera.isConnected }
 *         check("alliance") {
 *             if (alliance == Alliance.RED) CheckResult.pass("alliance", "RED")
 *             else CheckResult.fail("alliance", "alliance not selected")
 *         }
 *     }
 *     monitors {
 *         batteryVoltage { voltage.voltage }
 *         loopTime()
 *         stale("camera-frame", warnAgeSeconds = 0.25, failAgeSeconds = 1.0) {
 *             camera.lastFrameNanos
 *         }
 *     }
 * }
 * val report = health.runPreflight()
 * // in the loop: health.updateMonitors()
 * ```
 */

/** Builds a [HealthSystem] with the builder as receiver. */
fun healthSystem(
    clock: Clock? = null,
    mirrorFaultsToLogger: Boolean = true,
    block: HealthSystemBuilder.() -> Unit,
): HealthSystem {
    val system = HealthSystem(clock, mirrorFaultsToLogger)
    HealthSystemBuilder(system).block()
    return system
}

/** Adds checks/monitors/faults to an existing system; returns it for chaining. */
fun HealthSystem.configure(block: HealthSystemBuilder.() -> Unit): HealthSystem {
    HealthSystemBuilder(this).block()
    return this
}

/**
 * Configures the process-wide [HealthSystem.shared] — the one the
 * dashboard Health page shows by default — and returns it. Call it
 * once per process: registering the same check/monitor name twice
 * throws, so a second wiring must [HealthSystem.resetShared] first.
 */
fun sharedHealthSystem(block: HealthSystemBuilder.() -> Unit): HealthSystem =
    HealthSystem.shared().configure(block)

class HealthSystemBuilder(private val system: HealthSystem) {

    /** Registers what a fault code means; see [FaultDefinition]. */
    fun fault(
        code: String,
        severity: FaultSeverity,
        source: String = "",
        description: String = "",
    ) {
        system.faults().register(FaultDefinition(code, severity, source, description))
    }

    fun preflight(block: PreflightBuilder.() -> Unit) {
        PreflightBuilder(system.preflight()).block()
    }

    fun monitors(block: MonitorBuilder.() -> Unit) {
        MonitorBuilder(system.monitors()).block()
    }
}

class PreflightBuilder(private val preflight: Preflight) {

    fun add(check: HealthCheck) {
        preflight.add(check)
    }

    /** A check returning a full [CheckResult]. */
    fun check(name: String, body: () -> CheckResult) {
        preflight.add(HealthChecks.of(name) { body() })
    }

    /** An optional check: failure warns, never benches the robot. */
    fun optionalCheck(name: String, body: () -> CheckResult) {
        preflight.add(HealthChecks.optional(HealthChecks.of(name) { body() }))
    }

    fun booleanCheck(
        name: String,
        passMessage: String = "ok",
        failMessage: String = "failed",
        condition: () -> Boolean,
    ) {
        preflight.add(HealthChecks.booleanCheck(name, { condition() }, passMessage, failMessage))
    }

    fun booleanWarnCheck(
        name: String,
        passMessage: String = "ok",
        warnMessage: String = "warning",
        condition: () -> Boolean,
    ) {
        preflight.add(
            HealthChecks.booleanWarnCheck(name, { condition() }, passMessage, warnMessage),
        )
    }

    /** Battery voltage check; warn below 12 V, fail below 11 V by default. */
    fun batteryVoltage(
        name: String = "battery",
        warnBelow: Double = HealthChecks.DEFAULT_BATTERY_WARN_VOLTS,
        failBelow: Double = HealthChecks.DEFAULT_BATTERY_FAIL_VOLTS,
        voltage: () -> Double,
    ) {
        preflight.add(HealthChecks.batteryVoltage(name, { voltage() }, warnBelow, failBelow))
    }

    fun atLeast(
        name: String,
        warnBelow: Double,
        failBelow: Double,
        unit: String = "",
        value: () -> Double,
    ) {
        preflight.add(HealthChecks.atLeast(name, { value() }, warnBelow, failBelow, unit))
    }

    fun atMost(
        name: String,
        warnAbove: Double,
        failAbove: Double,
        unit: String = "",
        value: () -> Double,
    ) {
        preflight.add(HealthChecks.atMost(name, { value() }, warnAbove, failAbove, unit))
    }

    fun inRange(
        name: String,
        min: Double,
        max: Double,
        warnMargin: Double = 0.0,
        unit: String = "",
        value: () -> Double,
    ) {
        preflight.add(HealthChecks.inRange(name, { value() }, min, max, warnMargin, unit))
    }

    /** Optional boolean check: failure warns, never benches the robot. */
    fun optionalBooleanCheck(
        name: String,
        failMessage: String = "failed",
        condition: () -> Boolean,
    ) {
        preflight.add(HealthChecks.optionalBooleanCheck(name, { condition() }, failMessage))
    }

    /** Passes when the supplier returns non-null (device found, config loaded). */
    fun notNull(
        name: String,
        failMessage: String = "missing",
        supplier: () -> Any?,
    ) {
        preflight.add(HealthChecks.notNull(name, { supplier() }, failMessage))
    }

    /** Passes when the supplied text equals [expected] (alliance, start pose). */
    fun valueEquals(name: String, expected: String, supplier: () -> String?) {
        preflight.add(HealthChecks.valueEquals(name, { supplier() }, expected))
    }
}

class MonitorBuilder(private val monitors: MonitorRegistry) {

    fun add(monitor: HealthMonitor) {
        monitors.add(monitor)
    }

    /** Battery voltage monitor; warn below 12 V, fail below 11 V by default. */
    fun batteryVoltage(
        name: String = "battery",
        warnBelow: Double = HealthChecks.DEFAULT_BATTERY_WARN_VOLTS,
        failBelow: Double = HealthChecks.DEFAULT_BATTERY_FAIL_VOLTS,
        voltage: () -> Double,
    ) {
        monitors.add(Monitors.batteryVoltage(name, { voltage() }, warnBelow, failBelow))
    }

    fun lowThreshold(
        name: String,
        warnBelow: Double,
        failBelow: Double,
        unit: String = "",
        value: () -> Double,
    ) {
        monitors.add(Monitors.lowThreshold(name, { value() }, warnBelow, failBelow, unit))
    }

    fun highThreshold(
        name: String,
        warnAbove: Double,
        failAbove: Double,
        unit: String = "",
        value: () -> Double,
    ) {
        monitors.add(Monitors.highThreshold(name, { value() }, warnAbove, failAbove, unit))
    }

    fun currentDraw(
        name: String = "current",
        warnAbove: Double = Monitors.DEFAULT_CURRENT_WARN_AMPS,
        failAbove: Double = Monitors.DEFAULT_CURRENT_FAIL_AMPS,
        amps: () -> Double,
    ) {
        monitors.add(Monitors.currentDraw(name, { amps() }, warnAbove, failAbove))
    }

    fun booleanMonitor(
        name: String,
        okMessage: String = "ok",
        failMessage: String = "failed",
        condition: () -> Boolean,
    ) {
        monitors.add(Monitors.booleanMonitor(name, { condition() }, okMessage, failMessage))
    }

    /** Freshness monitor over a last-update timestamp in clock nanos. */
    fun stale(
        name: String,
        warnAgeSeconds: Double = Monitors.DEFAULT_STALE_WARN_SECONDS,
        failAgeSeconds: Double = Monitors.DEFAULT_STALE_FAIL_SECONDS,
        lastUpdateNanos: () -> Long,
    ) {
        monitors.add(Monitors.stale(name, { lastUpdateNanos() }, warnAgeSeconds, failAgeSeconds))
    }

    /** Loop-time monitor measuring the gap between registry ticks. */
    fun loopTime(
        name: String = "loop",
        warnMillis: Double = LoopMonitor.DEFAULT_WARN_MILLIS,
        failMillis: Double = LoopMonitor.DEFAULT_FAIL_MILLIS,
    ): LoopMonitor {
        val monitor = LoopMonitor(name, warnMillis, failMillis)
        monitors.add(monitor)
        return monitor
    }

    /** Passes while the condition holds, warns when it drops. */
    fun booleanWarnMonitor(
        name: String,
        okMessage: String = "ok",
        warnMessage: String = "warning",
        condition: () -> Boolean,
    ) {
        monitors.add(Monitors.booleanWarnMonitor(name, { condition() }, okMessage, warnMessage))
    }

    /** Range monitor: fail outside [min, max], warn near an edge. */
    fun range(
        name: String,
        min: Double,
        max: Double,
        warnMargin: Double = 0.0,
        unit: String = "",
        value: () -> Double,
    ) {
        monitors.add(Monitors.range(name, { value() }, min, max, warnMargin, unit))
    }

    /** Freshness monitor when the source already reports its age in seconds. */
    fun age(
        name: String,
        warnAgeSeconds: Double = Monitors.DEFAULT_STALE_WARN_SECONDS,
        failAgeSeconds: Double = Monitors.DEFAULT_STALE_FAIL_SECONDS,
        ageSeconds: () -> Double,
    ) {
        monitors.add(Monitors.age(name, { ageSeconds() }, warnAgeSeconds, failAgeSeconds))
    }

    /** Jam/stall detector; see [StallMonitor]. */
    fun stall(
        name: String,
        minPower: Double = 0.2,
        minVelocity: Double = 1.0,
        warnAfterSeconds: Double = 0.5,
        failAfterSeconds: Double = 1.5,
        power: () -> Double,
        velocity: () -> Double,
    ): StallMonitor {
        val monitor = StallMonitor.builder(name)
            .power { power() }
            .velocity { velocity() }
            .minPower(minPower)
            .minVelocity(minVelocity)
            .warnAfterSeconds(warnAfterSeconds)
            .failAfterSeconds(failAfterSeconds)
            .build()
        monitors.add(monitor)
        return monitor
    }
}

/** Registers a lambda check directly on a [Preflight]. */
fun Preflight.check(name: String, body: () -> CheckResult): Preflight =
    add(HealthChecks.of(name) { body() })

/** Registers a boolean check directly on a [Preflight]. */
fun Preflight.booleanCheck(
    name: String,
    passMessage: String = "ok",
    failMessage: String = "failed",
    condition: () -> Boolean,
): Preflight = add(HealthChecks.booleanCheck(name, { condition() }, passMessage, failMessage))

/** Safe to run a match; see [HealthSystem.isReady]. */
val HealthSystem.ready: Boolean
    get() = isReady()

/** Whole-robot status; see [HealthSystem.overallStatus]. */
val HealthSystem.status: HealthStatus
    get() = overallStatus()

/** Active faults, worst first; see [HealthFaultRegistry.activeFaults]. */
val HealthFaultRegistry.active: List<HealthFault>
    get() = activeFaults()
