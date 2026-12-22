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
 * The flat form covers most robots — tuning as properties,
 * registrations at the top level, defaults everywhere else:
 *
 * ```kotlin
 * val power = powerSystem {
 *     voltage { voltageSensor.voltage }
 *     reserveAmps = 1.0
 *     loopBudgetMillis = 20.0
 *     maxTasksPerLoop = 4
 *     critical("drive", maxAmps = 12.0)
 *     high("shooter", minAmps = 1.5)
 *     consumer("intake")
 *     sheddable("leds")
 *     read("encoders") { readEncoders() }       // every loop
 *     read("imu", every = 2) { imu.update() }
 *     write("servos", every = 2) { servos.write() }
 *     motor("drive", hub = "control") { drive.power = it }
 *     servo("claw", hub = "expansion", tolerance = 0.002,
 *         maxRefreshHz = 50.0) { claw.position = it }
 *     bulkRead("control", "encoder") { encoder.ticks }
 * }
 * // in the loop: bulk snapshot + brownout/derate + due tasks,
 * // then the body, then queued writes flush (even on throw):
 * power.runLoop {
 *     power.requestPower("drive", drivePower, 9.6)
 *         .request("shooter", shooterAmps)
 *         .allocate()
 *     power.queueScaled("drive", drivePower)
 * }
 * ```
 *
 * The nested blocks (`budget { }`, `scheduler { }`, `writes { }`,
 * `bulkReads { }`, `brownout { }`) remain for grouped wiring and
 * the knobs the flat form does not expose; both forms mix freely
 * and registrations apply in call order.
 */

/** Builds a [PowerSystem] with the builder as receiver. */
fun powerSystem(
    clock: Clock? = null,
    block: PowerSystemBuilder.() -> Unit = {},
): PowerSystem {
    val builder = PowerSystemBuilder()
    builder.block()
    return builder.build(clock)
}

/** Builds a [PowerSystem] reading voltage from [voltage]. */
fun powerSystem(
    voltage: () -> Double,
    block: PowerSystemBuilder.() -> Unit = {},
): PowerSystem = powerSystem {
    this.voltage(voltage)
    block()
}

class PowerSystemBuilder {
    private var brownoutConfig: BrownoutConfig = BrownoutConfig.defaults()
    private val deferred = mutableListOf<(PowerSystem) -> Unit>()

    /** Total current budget in amps. Default 18. */
    var budgetAmps: Double = CurrentBudget.DEFAULT_BUDGET_AMPS

    /** Amps held back from allocation (hub, servos, sensors). */
    var reserveAmps: Double = 0.0

    /** Loop period above this (ms) counts as an overrun; 0 disables. */
    var loopBudgetMillis: Double = 0.0

    /** Max scheduled tasks run per loop; 0 = no cap. */
    var maxTasksPerLoop: Int = 0

    /** Time budget for due tasks per loop (ms); 0 = no budget. */
    var timeBudgetMillis: Double = 0.0

    /** Battery voltage source sampled by [PowerSystem.loop]. */
    fun voltage(supplier: () -> Double) {
        deferred += { it.setVoltageSupplier(supplier) }
    }

    /** Brownout tuning; see [BrownoutConfig]. */
    fun brownout(block: BrownoutConfigBuilder.() -> Unit) {
        brownoutConfig = BrownoutConfigBuilder().apply(block).build()
    }

    /** Brownout thresholds, other tuning at defaults. */
    fun brownout(warnVoltage: Double, criticalVoltage: Double) {
        brownoutConfig = BrownoutConfig.of(warnVoltage, criticalVoltage)
    }

    fun budget(
        amps: Double = CurrentBudget.DEFAULT_BUDGET_AMPS,
        reserveAmps: Double = 0.0,
        block: CurrentBudgetBuilder.() -> Unit = {},
    ) {
        budgetAmps = amps
        this.reserveAmps = reserveAmps
        deferred += { system ->
            CurrentBudgetBuilder(system.budget()).block()
        }
    }

    fun scheduler(
        maxTasksPerLoop: Int = 0,
        timeBudgetMillis: Double = 0.0,
        block: HardwareSchedulerBuilder.() -> Unit = {},
    ) {
        this.maxTasksPerLoop = maxTasksPerLoop
        this.timeBudgetMillis = timeBudgetMillis
        deferred += { system ->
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
        this.loopBudgetMillis = loopBudgetMillis
    }

    /** Whether brownout state drives the budget derate. */
    fun autoDerate(enabled: Boolean) {
        deferred += { it.setAutoDerate(enabled) }
    }

    // ---- flat registrations (no nested block needed) ----------------

    fun consumer(
        name: String,
        priority: CurrentPriority = CurrentPriority.NORMAL,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) {
        deferred += { it.consumer(name, priority, maxAmps, minAmps) }
    }

    fun critical(
        name: String,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) = consumer(name, CurrentPriority.CRITICAL, maxAmps, minAmps)

    fun high(
        name: String,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) = consumer(name, CurrentPriority.HIGH, maxAmps, minAmps)

    fun normal(
        name: String,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) = consumer(name, CurrentPriority.NORMAL, maxAmps, minAmps)

    fun low(
        name: String,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) = consumer(name, CurrentPriority.LOW, maxAmps, minAmps)

    fun sheddable(
        name: String,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) = consumer(name, CurrentPriority.SHEDDABLE, maxAmps, minAmps)

    /** A read task, every [every] loops (default: every loop). */
    fun read(name: String, every: Int = 1, body: () -> Unit) {
        deferred += { it.read(name, every, body) }
    }

    /** A write task, every [every] loops (default: every loop). */
    fun write(name: String, every: Int = 1, body: () -> Unit) {
        deferred += { it.write(name, every, body) }
    }

    /** An [TaskKind.OTHER] task, every [every] loops. */
    fun task(name: String, every: Int = 1, body: () -> Unit) {
        deferred += { it.scheduler().task(name, every, body) }
    }

    /** Runs [body] once, [delayLoops] loops from the first loop. */
    fun oneShot(name: String, delayLoops: Int = 0, body: () -> Unit) {
        deferred += { it.oneShot(name, delayLoops, body) }
    }

    /** Brownout transition listener. */
    fun onBrownout(listener: (BrownoutEvent) -> Unit) {
        deferred += { it.onBrownout(listener) }
    }

    fun motor(
        name: String,
        hub: String = WriteChannel.DEFAULT_HUB,
        tolerance: Double = WriteChannel.DEFAULT_TOLERANCE,
        maxRefreshHz: Double = 0.0,
        writer: (Double) -> Unit,
    ) {
        writes { motor(name, hub, tolerance, maxRefreshHz, writer) }
    }

    fun servo(
        name: String,
        hub: String = WriteChannel.DEFAULT_HUB,
        tolerance: Double = WriteChannel.DEFAULT_TOLERANCE,
        maxRefreshHz: Double = 0.0,
        writer: (Double) -> Unit,
    ) {
        writes { servo(name, hub, tolerance, maxRefreshHz, writer) }
    }

    fun crServo(
        name: String,
        hub: String = WriteChannel.DEFAULT_HUB,
        tolerance: Double = WriteChannel.DEFAULT_TOLERANCE,
        maxRefreshHz: Double = 0.0,
        writer: (Double) -> Unit,
    ) {
        writes { crServo(name, hub, tolerance, maxRefreshHz, writer) }
    }

    /** Photon parallel-across-hubs switches, per kind. */
    fun parallelize(motors: Boolean = true, servos: Boolean = true) {
        writes { parallelize(motors, servos) }
    }

    /** A hub's pre-refresh hook (`hub::clearBulkCache`). */
    fun bulkHub(hub: String, clearAction: () -> Unit) {
        deferred += { it.bulkHub(hub, clearAction) }
    }

    /**
     * A cached bulk read. Fetch the handle after building with
     * `power.bulkReads().get<T>(name)`, or register through
     * [PowerSystem.bulkRead] when you want it in hand.
     */
    fun <T> bulkRead(hub: String, name: String, supplier: () -> T) {
        deferred += { it.bulkRead(hub, name, supplier) }
    }

    /** A cached bulk read on the default hub. */
    fun <T> bulkRead(name: String, supplier: () -> T) {
        deferred += { it.bulkRead(name, supplier) }
    }

    internal fun build(clock: Clock?): PowerSystem {
        val system = PowerSystem(clock, brownoutConfig, budgetAmps)
        system.budget().setReserveAmps(reserveAmps)
        system.profiler().setLoopBudgetMillis(loopBudgetMillis)
        system.scheduler().setMaxTasksPerLoop(maxTasksPerLoop)
        system.scheduler().setTimeBudgetMillis(timeBudgetMillis)
        deferred.forEach { it(system) }
        return system
    }
}

/** Builds a [BrownoutConfig] with property-style tuning. */
fun brownoutConfig(block: BrownoutConfigBuilder.() -> Unit): BrownoutConfig =
    BrownoutConfigBuilder().apply(block).build()

/** Thresholds only; every other knob at its default. */
fun brownoutConfig(warnVoltage: Double, criticalVoltage: Double): BrownoutConfig =
    BrownoutConfig.of(warnVoltage, criticalVoltage)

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
        budget.register(name, priority, maxAmps, minAmps)
    }

    fun critical(
        name: String,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) = consumer(name, CurrentPriority.CRITICAL, maxAmps, minAmps)

    fun high(
        name: String,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) = consumer(name, CurrentPriority.HIGH, maxAmps, minAmps)

    fun normal(
        name: String,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) = consumer(name, CurrentPriority.NORMAL, maxAmps, minAmps)

    fun low(
        name: String,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) = consumer(name, CurrentPriority.LOW, maxAmps, minAmps)

    fun sheddable(
        name: String,
        maxAmps: Double = Double.POSITIVE_INFINITY,
        minAmps: Double = 0.0,
    ) = consumer(name, CurrentPriority.SHEDDABLE, maxAmps, minAmps)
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

/** Times [body] as a profiler section, returning its value. */
inline fun <T> PowerSystem.measured(name: String, body: () -> T): T =
    profiler().measured(name, body)

/** Registers a consumer with named arguments. */
fun CurrentBudget.consumer(
    name: String,
    priority: CurrentPriority = CurrentPriority.NORMAL,
    maxAmps: Double = Double.POSITIVE_INFINITY,
    minAmps: Double = 0.0,
): CurrentBudget = register(name, priority, maxAmps, minAmps)

fun CurrentBudget.critical(
    name: String,
    maxAmps: Double = Double.POSITIVE_INFINITY,
    minAmps: Double = 0.0,
): CurrentBudget = consumer(name, CurrentPriority.CRITICAL, maxAmps, minAmps)

fun CurrentBudget.high(
    name: String,
    maxAmps: Double = Double.POSITIVE_INFINITY,
    minAmps: Double = 0.0,
): CurrentBudget = consumer(name, CurrentPriority.HIGH, maxAmps, minAmps)

fun CurrentBudget.sheddable(
    name: String,
    maxAmps: Double = Double.POSITIVE_INFINITY,
    minAmps: Double = 0.0,
): CurrentBudget = consumer(name, CurrentPriority.SHEDDABLE, maxAmps, minAmps)

/** `budget["drive"] = amps` — sets a consumer's demand. */
operator fun CurrentBudget.set(name: String, amps: Double) {
    request(name, amps)
}

/** `allocation["drive"]` — the consumer's power scale in [0, 1]. */
operator fun Allocation.get(name: String): Double = scaleFor(name)

/** `power["drive"] = value` — queues a coalesced write. */
operator fun PowerSystem.set(name: String, value: Double) {
    queue(name, value)
}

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
        writes.parallelize(motors, servos)
    }
}

/** Queue a value; see [WriteCoalescer.queue]. */
operator fun WriteCoalescer.set(name: String, value: Double): Boolean =
    queue(name, value)

/** Register a cached bulk read with a trailing lambda. */
fun <T> BulkReadCache.read(
    hub: String,
    name: String,
    supplier: () -> T,
): BulkReadCache.CachedValue<T> = register(hub, name, supplier)
