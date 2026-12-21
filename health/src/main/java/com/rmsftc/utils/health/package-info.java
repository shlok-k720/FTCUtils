/**
 * Robot health, pure JVM: preflight checks you run before a match
 * ({@link com.rmsftc.utils.health.Preflight}), a typed fault registry
 * for "what is wrong right now"
 * ({@link com.rmsftc.utils.health.HealthFaultRegistry}), and
 * continuous monitors you tick in the loop
 * ({@link com.rmsftc.utils.health.MonitorRegistry}), tied together by
 * {@link com.rmsftc.utils.health.HealthSystem}.
 *
 * <p>Nothing here touches FTC hardware types: checks and monitors
 * take suppliers ({@code () -> batteryVoltage}, {@code () -> camera.isConnected()}),
 * so the same code runs in unit tests, in a desktop simulator, and on
 * the robot. The UtilDashboard page that displays all of this lives
 * in the {@code ftc} module
 * ({@code com.rmsftc.utils.ftc.dashboard.pages.HealthPage}), because
 * the dashboard {@code Page} type lives there and {@code ftc} already
 * depends on this module — depending back would be a cycle.
 */
package com.rmsftc.utils.health;
