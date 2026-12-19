package com.rmsftc.utils.ftc.daemons

/**
 * Registers a lambda daemon with [Daemons] and returns its handle.
 *
 * ```kotlin
 * val watchdog = registerDaemon("watchdog") { ctx ->
 *     // bookkeeping only — never hardware
 * }
 * Daemons.start()
 * ```
 */
fun registerDaemon(
    name: String,
    priority: Int = 0,
    tick: (DaemonContext) -> Unit,
): Daemon = Daemons.register(name, priority) { context -> tick(context) }

fun registerDaemon(daemon: Daemon): Boolean = Daemons.register(daemon)

/** Builds a named lambda [Daemon] without registering it. */
fun daemon(
    name: String,
    priority: Int = 0,
    tick: (DaemonContext) -> Unit,
): Daemon = object : Daemon {
    override fun tick(context: DaemonContext) = tick(context)
    override fun priority(): Int = priority
    override fun name(): String = name
}
