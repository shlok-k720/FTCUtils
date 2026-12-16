package com.rmsftc.utils.logger

/**
 * Kotlin forms of the [Logger] calls whose Java shapes are awkward
 * from Kotlin: lazy messages as trailing lambdas instead of
 * `Supplier`, and typed calls as extensions on the [LogType] so a
 * module reads `BAType.CMD1.debug("Scheduler") { "ran $command" }`.
 * The message lambda runs only when the event will be delivered,
 * exactly like the Java lazy forms.
 */

public inline fun LogType.debug(caption: String, crossinline message: () -> String) {
    Logger.debug(this, caption) { message() }
}

public inline fun LogType.info(caption: String, crossinline message: () -> String) {
    Logger.info(this, caption) { message() }
}

public inline fun LogType.warn(caption: String, crossinline message: () -> String) {
    Logger.warn(this, caption) { message() }
}

public inline fun LogType.error(caption: String, crossinline message: () -> String) {
    Logger.error(this, caption) { message() }
}

public fun LogType.debug(caption: String, message: String) {
    Logger.debug(this, caption, message)
}

public fun LogType.info(caption: String, message: String) {
    Logger.info(this, caption, message)
}

public fun LogType.warn(caption: String, message: String) {
    Logger.warn(this, caption, message)
}

public fun LogType.error(caption: String, message: String) {
    Logger.error(this, caption, message)
}

/** Untagged lazy debug; see [Logger.debug]. */
public inline fun logDebug(caption: String, crossinline message: () -> String) {
    Logger.debug(caption) { message() }
}

/** Untagged lazy info; see [Logger.info]. */
public inline fun logInfo(caption: String, crossinline message: () -> String) {
    Logger.info(caption) { message() }
}

/** Untagged lazy warn; see [Logger.warn]. */
public inline fun logWarn(caption: String, crossinline message: () -> String) {
    Logger.warn(caption) { message() }
}

/** Untagged lazy error; see [Logger.error]. */
public inline fun logError(caption: String, crossinline message: () -> String) {
    Logger.error(caption) { message() }
}

/**
 * Throttled typed log with a trailing lambda; see [Logger.logEvery].
 * Returns true when the event was delivered.
 */
public inline fun LogType.logEvery(
    level: LogLevel,
    key: String,
    intervalMs: Long,
    caption: String,
    crossinline message: () -> String
): Boolean = Logger.logEvery(this, level, key, intervalMs, caption) { message() }

/** Numeric sample for graphing; see [Logger.logValue]. */
public fun logValue(name: String, value: Double) {
    Logger.logValue(name, value)
}

/** Typed numeric sample; see [Logger.logValue]. */
public fun LogType.logValue(name: String, value: Double) {
    Logger.logValue(this, name, value)
}
