package com.rmsftc.utils.health;

/**
 * One preflight check: a named, passive probe of one thing that must
 * be true before the robot runs — battery charged, camera connected,
 * encoders reading, alliance selected.
 *
 * <p>Checks must be <b>passive</b>: read sensors and state, never
 * drive motors or move mechanisms. {@link Preflight} runs them on
 * whatever thread calls {@code runAll()} (the OpMode init thread, or
 * a dashboard server thread when the Health page's Run button is
 * pressed), so a check that moves hardware is a safety bug, not a
 * health check. Keep them quick, too: they run sequentially and the
 * report shows each one's duration.
 *
 * <p>Most checks are one-liners through {@link HealthChecks}:
 *
 * <pre>
 * preflight.add(HealthChecks.atLeast("battery",
 *         () -&gt; voltageSensor.getVoltage(), 12.0, 11.0, "V"));
 * preflight.add(HealthChecks.booleanCheck("camera",
 *         () -&gt; limelight.isConnected(), "connected", "not connected"));
 * </pre>
 *
 * <p>Implement this interface directly when a check needs its own
 * class (state, several readings, a category). Throwing from
 * {@link #run()} is safe: {@code Preflight} turns the exception into
 * a {@code FAIL} result naming it, and keeps running the rest.
 */
public interface HealthCheck {

    /** Unique within a {@link Preflight}, e.g. {@code "battery"}. */
    String name();

    /** Runs the probe. See the class docs: passive and quick. */
    CheckResult run() throws Exception;

    /** Grouping for display, e.g. {@code "power"}, {@code "sensors"}. */
    default String category() {
        return "general";
    }

    /** One line on what this verifies and what to do when it fails. */
    default String description() {
        return "";
    }

    /**
     * Required checks gate readiness: a required {@code FAIL} makes
     * the preflight report not-ready. Optional checks only degrade
     * the overall status to {@code WARN}.
     */
    default boolean required() {
        return true;
    }

    /** Disabled checks report {@code SKIPPED} without running. */
    default boolean enabled() {
        return true;
    }
}
