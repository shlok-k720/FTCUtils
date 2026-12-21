package com.rmsftc.utils.power

import com.rmsftc.utils.Clock
import com.rmsftc.utils.power.caching.BulkCacheMode
import com.rmsftc.utils.power.caching.BulkReadCache
import com.rmsftc.utils.power.caching.WriteChannel
import com.rmsftc.utils.power.caching.WriteCoalescer
import com.rmsftc.utils.power.caching.WriteKind

/**
 * Kotlin surface for the power module: a builder DSL that reads
 * like the wiring it builds, plus trailing-lambda forms of the
 * common registrations.
 *
 * ```kotlin
 * val power = powerSystem {
 *     voltage { voltageSensor.voltage }
 *     brownout {
 *         warnVoltage = 11.5
 *         criticalVoltage = 10.5
 *     }
 *     budget(amps = 18.0, reserveAmps = 1.0) {
 *         consumer("drive", CurrentPriority.CRITICAL, maxAmps = 12.0)
 *         consumer("shooter", CurrentPriority.HIGH, minAmps = 1.5)
 *         consumer("intake")
 *     }
 *     scheduler(maxTasksPerLoop = 4) {
 *         read("bulk-read", every = 1) { hub.bulkRead() }
 *         read("imu", every = 2) { imu.update() }
 *         write("servos", every = 2) { servos.write() }
 *     }
 *     profiler(loopBudgetMillis = 20.0)
 * }
 * // in the loop:
 * power.loop()
 * val allocation = power.budget.request("drive", driveAmps).allocate()
 * drive.power = allocation.applyToPower("drive", drivePower)
 * ```
 */

/** Builds a [PowerSystem] with the builder as receiver. */
fun powerSystem(
    clock: Clock? = null,
    block: PowerSystemBuilder.() -> Unit,
): PowerSystem {
    val builder = PowerSystemBuilder()
    builder.block()
    return builder.build(clock)
}

class PowerSystemBuilder {
    private var brownoutConfig: BrownoutConfig = BrownoutConfig.defaults()
    private var budgetAmps: Double = CurrentBudget.DEFAULT_BUDGET_AMPS
    private val deferred = mutableListOf<(PowerSystem) -> Unit>()

    /** Battery voltage source sampled by [PowerSystem.loop]. */
    fun voltage(supplier: () -> Double) {
        deferred += { it.setVoltageSupplier(supplier) }
    }

    /** Brownout tuning; see [BrownoutConfig]. */
    fun brownout(block: BrownoutConfigBuilder.() -> Unit) {
        brownoutConfig = BrownoutConfigBuilder().apply(block).build()
    }

    fun budget(
        amps: Double = CurrentBudget.DEFAULT_BUDGET_AMPS,
        reserveAmps: Double = 0.0,
        block: CurrentBudgetBuilder.() -> Unit = {},
    ) {
        budgetAmps = amps
        deferred += { system ->
            system.budget().setReserveAmps(reserveAmps)
            CurrentBudgetBuilder(system.budget()).block()
        }
    }

    fun scheduler(
        maxTasksPerLoop: Int = 0,
        timeBudgetMillis: Double = 0.0,
        block: HardwareSchedulerBuilder.() -> Unit = {},
    ) {
        deferred += { system ->
            system.scheduler().setMaxTasksPerLoop(maxTasksPerLoop)
            system.scheduler().setTimeBudgetMillis(timeBudgetMillis)
            HardwareSchedulerBuilder(system.scheduler()).block()
        }
    }

    /** Photon-style coalesced writes; see [WriteCoalescer]. */
    fun writes(block: WriteCoalescerBuilder.() -> Unit) {
        deferred += { WriteCoalescerBuilder(it.writes()).block() }
    }

    /** Manual bulk-read snapshot; see [BulkReadCache]. */
    fun bulkReads(
        mode: BulkCacheMode = BulkCacheMode.MANUAL,
        block: BulkReadCache.() -> Unit = {},
    ) {
        deferred += {
            it.bulkReads().setMode(mode)
            it.bulkReads().block()
        }
    }

    fun profiler(loopBudgetMillis: Double = 0.0) {
        deferred += { it.profiler().setLoopBudgetMillis(loopBudgetMillis) }
    }

    /** Whether brownout state drives the budget derate. */
    fun autoDerate(enabled: Boolean) {
        deferred += { it.setAutoDerate(enabled) }
    }

    internal fun build(clock: Clock?): PowerSystem {
        val system = PowerSystem(clock, brownoutConfig, budgetAmps)
        deferred.forEach { it(system) }
        return system
    }
}

/** Builds a [BrownoutConfig] with property-style tuning. */
fun brownoutConfig(block: BrownoutConfigBuilder.() -> Unit): BrownoutConfig =
    BrownoutConfigBuilder().apply(block).build()

class BrownoutConfigBuilder {
    var warnVoltage: Double = 11.5
    var criticalVoltage: Double = 10.5
    var recoveryHysteresisVolts: Double = 0.4
    var confirmSamples: Int = 3
    var recoverySamples: Int = 5
    var smoothingAlpha: Double = 0.35
    var warnDerateFactor: Double = 0.75
    var criticalDerateFactor: Double = 0.45
    var minValidVoltage: Double = 5.0
    var maxValidVoltage: Double = 20.0
    var sagRateWarnVoltsPerSecond: Double = 2.0

    fun build(): BrownoutConfig = BrownoutConfig.builder()
        .warnVoltage(warnVoltage)
        .criticalVoltage(criticalVoltage)
        .recoveryHysteresisVolts(recoveryHysteresisVolts)
        .confirmSamples(confirmSamples)
        .recoverySamples(recoverySamples)
        .smoothingAlpha(smoothingAlpha)
        .warnDerateFactor(warnDerateFactor)
        .criticalDerateFactor(criticalDerateFactor)
        .validVoltageRange(minValidVoltage, maxValidVoltage)
        .sagRateWarnVoltsPerSecond(sagRateWarnVoltsPerSecond)
        .build()
}

class CurrentBudgetBuilder(private val budget: CurrentBudget) {

    fun consumer(
        name: String,
        priority: CurrentPriority = CurrentPriority.NORMAL,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) {
        budget.register(
            CurrentConsumer.builder(name)
                .priority(priority)
                .maxAmps(maxAmps)
                .minAmps(minAmps)
                .build(),
        )
    }
}

class HardwareSchedulerBuilder(private val scheduler: HardwareScheduler) {

    fun read(
        name: String,
        every: Int = 1,
        phase: Int = -1,
        priority: Int = 0,
        body: () -> Unit,
    ) {
        scheduler.register(name, TaskKind.READ, every, phase, priority, body)
    }

    fun write(
        name: String,
        every: Int = 1,
        phase: Int = -1,
        priority: Int = 0,
        body: () -> Unit,
    ) {
        scheduler.register(name, TaskKind.WRITE, every, phase, priority, body)
    }

    fun task(
        name: String,
        kind: TaskKind = TaskKind.OTHER,
        every: Int = 1,
        phase: Int = -1,
        priority: Int = 0,
        body: () -> Unit,
    ) {
        scheduler.register(name, kind, every, phase, priority, body)
    }

    fun oneShot(
        name: String,
        kind: TaskKind = TaskKind.OTHER,
        delayLoops: Int = 0,
        body: () -> Unit,
    ) {
        scheduler.oneShot(name, kind, delayLoops, body)
    }
}

/** Trailing-lambda read task; see [HardwareScheduler.read]. */
fun HardwareScheduler.readTask(
    name: String,
    every: Int = 1,
    body: () -> Unit,
): HardwareScheduler = read(name, every, body)

/** Trailing-lambda write task; see [HardwareScheduler.write]. */
fun HardwareScheduler.writeTask(
    name: String,
    every: Int = 1,
    body: () -> Unit,
): HardwareScheduler = write(name, every, body)

/** Times [body] as a profiler section, returning its value. */
inline fun <T> LoopProfiler.measured(name: String, body: () -> T): T {
    val scope = scope(name)
    try {
        return body()
    } finally {
        scope.close()
    }
}

/** Registers a consumer with named arguments. */
fun CurrentBudget.consumer(
    name: String,
    priority: CurrentPriority = CurrentPriority.NORMAL,
    maxAmps: Double = Double.POSITIVE_INFINITY,
    minAmps: Double = 0.0,
): CurrentBudget = register(
    CurrentConsumer.builder(name)
        .priority(priority)
        .maxAmps(maxAmps)
        .minAmps(minAmps)
        .build(),
)

/** Brownout transition listener as a trailing lambda. */
fun BrownoutDetector.onTransition(
    listener: (BrownoutEvent) -> Unit,
): BrownoutDetector {
    addListener(listener)
    return this
}

/** Builder for [WriteCoalescer] channels, Photon-style. */
class WriteCoalescerBuilder(private val writes: WriteCoalescer) {

    fun motor(
        name: String,
        hub: String = WriteChannel.DEFAULT_HUB,
        tolerance: Double = WriteChannel.DEFAULT_TOLERANCE,
        maxRefreshHz: Double = 0.0,
        writer: (Double) -> Unit,
    ) = channel(name, WriteKind.MOTOR, hub, tolerance, maxRefreshHz, writer)

    fun servo(
        name: String,
        hub: String = WriteChannel.DEFAULT_HUB,
        tolerance: Double = WriteChannel.DEFAULT_TOLERANCE,
        maxRefreshHz: Double = 0.0,
        writer: (Double) -> Unit,
    ) = channel(name, WriteKind.SERVO, hub, tolerance, maxRefreshHz, writer)

    fun crServo(
        name: String,
        hub: String = WriteChannel.DEFAULT_HUB,
        tolerance: Double = WriteChannel.DEFAULT_TOLERANCE,
        maxRefreshHz: Double = 0.0,
        writer: (Double) -> Unit,
    ) = channel(name, WriteKind.CR_SERVO, hub, tolerance, maxRefreshHz, writer)

    fun channel(
        name: String,
        kind: WriteKind,
        hub: String = WriteChannel.DEFAULT_HUB,
        tolerance: Double = WriteChannel.DEFAULT_TOLERANCE,
        maxRefreshHz: Double = 0.0,
        writer: (Double) -> Unit,
    ) {
        writes.register(
            WriteChannel.builder(name, kind, hub, writer)
                .tolerance(tolerance)
                .maxRefreshHz(maxRefreshHz)
                .build(),
        )
    }

    /** Photon's switches: parallelize across hubs, per kind. */
    fun parallelize(motors: Boolean = true, servos: Boolean = true) {
        writes.setParallelizeMotors(motors)
        writes.setParallelizeServos(servos)
    }
}

/** Queue a value; see [WriteCoalescer.queue]. */
fun WriteCoalescer.set(name: String, value: Double): Boolean =
    queue(name, value)

/** Register a cached bulk read with a trailing lambda. */
fun <T> BulkReadCache.read(
    hub: String,
    name: String,
    supplier: () -> T,
): BulkReadCache.CachedValue<T> = register(hub, name, supplier)
