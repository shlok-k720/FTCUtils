package com.rmsftc.utils.control.sysid

/**
 * Kotlin surface for SysId: builder DSLs in idiomatic form.
 *
 * ```
 * val config = sysIdConfig {
 *     positionBounds(0.0, 3000.0)
 *     maxPower(0.6)
 *     quasistaticRampRate(0.05)
 * }
 * val runner = SysIdRunner(mechanism, config)
 * runner.startAll()
 * // in the loop: runner.update(dt)
 * val result = runner.analyze()
 * ```
 */

/** Builds a [SysIdConfig] with the builder as receiver. */
fun sysIdConfig(block: SysIdConfig.Builder.() -> Unit): SysIdConfig =
    SysIdConfig.builder().apply(block).build()

/** Builds analyzer options with the builder as receiver. */
fun sysIdOptions(block: SysIdAnalyzer.Options.Builder.() -> Unit): SysIdAnalyzer.Options =
    SysIdAnalyzer.options().apply(block).build()

/** Fits this data; same as [SysIdAnalyzer.analyze]. */
fun SysIdData.analyze(
    options: SysIdAnalyzer.Options = SysIdAnalyzer.Options.defaults(),
): SysIdResult = SysIdAnalyzer.analyze(this, options)
