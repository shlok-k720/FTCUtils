package com.rmsftc.utils.ballistics;

import com.rmsftc.utils.estimation.PoseVelocity;
import com.rmsftc.utils.logger.LogLevel;
import com.rmsftc.utils.logger.Logger;
import com.rmsftc.utils.math.Pose;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShadowShooterTest {

    private static final Pose POSE = new Pose(24, 72, 0);

    @AfterEach
    void tearDown() {
        Logger.reset();
    }

    private static ShadowShooter shadow(boolean logging) {
        ShooterSolver solver = new ProjectileShooterSolver(ShooterConfig.builder()
                .heightsInches(12, 38)
                .fixedLaunchAngleDegrees(64)
                .build());
        return ShadowShooter.builder(solver)
                .loggingEnabled(logging)
                .logIntervalMillis(0)
                .build();
    }

    private static double solverVelocity(ShadowShooter shadow) {
        return shadow.solver().solve(POSE, PoseVelocity.zero(), 120, 72)
                .commandedVelocityInchesPerSecond();
    }

    @Test
    void matchingCurrentCommandMatchesWithZeroDelta() {
        ShadowShooter shadow = shadow(false);
        double v = solverVelocity(shadow);
        ShotComparison c = shadow.observe(POSE, PoseVelocity.zero(), 120, 72,
                CurrentShot.of(v, 64, 0));
        assertTrue(c.matches(), c.summary());
        assertEquals(0.0, c.velocityDeltaInchesPerSecond(), 1e-9);
        assertEquals(0.0, c.headingDeltaDegrees(), 1e-9);
    }

    @Test
    void deltaIsSolverMinusCurrentWithPercent() {
        ShadowShooter shadow = shadow(false);
        double v = solverVelocity(shadow);
        // Current commands 10% less than the solver wants.
        ShotComparison c = shadow.observe(POSE, PoseVelocity.zero(), 120, 72,
                CurrentShot.velocityAndHeading(v / 1.1, 0));
        assertFalse(c.matches(), c.summary());
        assertTrue(c.velocityDeltaInchesPerSecond() > 0);
        assertEquals(10.0, c.velocityDeltaPercent(), 1e-9);
        assertTrue(Double.isNaN(c.angleDeltaDegrees()),
                "uncompared angle has NaN delta");
    }

    @Test
    void headingDeltaWraps() {
        ShadowShooter shadow = shadow(false);
        double v = solverVelocity(shadow);
        // Solver heading is 0; current aims at 359 degrees: delta +1, not -359.
        ShotComparison c = shadow.observe(POSE, PoseVelocity.zero(), 120, 72,
                CurrentShot.velocityAndHeading(v, Math.toRadians(359)));
        assertEquals(1.0, c.headingDeltaDegrees(), 1e-9);
        assertTrue(c.matches(), c.summary());
    }

    @Test
    void passThroughReturnsCurrentUnchanged() {
        ShadowShooter shadow = shadow(false);
        CurrentShot current = CurrentShot.of(123, 64, 0.5);
        CurrentShot driven = shadow.passThrough(
                POSE, new PoseVelocity(0, 30, 0), 120, 72, current);
        assertSame(current, driven, "shadow mode must not alter the command");
        assertEquals(1, shadow.stats().comparisons());
    }

    @Test
    void infeasibleSolverNeverMatches() {
        ShadowShooter shadow = shadow(false);
        // 10 in from a target 26 in above launch at 64 degrees: aim
        // line reaches 10*tan(64)=20.5 in < 26 in.
        ShotComparison c = shadow.observe(new Pose(110, 72, 0), PoseVelocity.zero(),
                120, 72, CurrentShot.velocityOnly(300));
        assertFalse(c.solution().feasible());
        assertFalse(c.matches());
        assertEquals(1, shadow.stats().infeasible());
    }

    @Test
    void statsAccumulateAndReset() {
        ShadowShooter shadow = shadow(false);
        double v = solverVelocity(shadow);
        shadow.observe(POSE, PoseVelocity.zero(), 120, 72,
                CurrentShot.velocityAndHeading(v, 0));                 // match
        shadow.observe(POSE, PoseVelocity.zero(), 120, 72,
                CurrentShot.velocityAndHeading(v - 20, Math.toRadians(3))); // diff
        ShadowStats stats = shadow.stats();
        assertEquals(2, stats.comparisons());
        assertEquals(1, stats.matches());
        assertEquals(0.5, stats.matchRate(), 1e-12);
        assertEquals(10.0, stats.meanAbsVelocityDeltaInchesPerSecond(), 1e-9);
        assertEquals(20.0, stats.maxAbsVelocityDeltaInchesPerSecond(), 1e-9);
        assertEquals(3.0, stats.maxAbsHeadingDeltaDegrees(), 1e-9);

        shadow.resetStats();
        assertEquals(0, shadow.stats().comparisons());
        assertTrue(Double.isNaN(shadow.stats().matchRate()));
    }

    @Test
    void loggingEmitsThrottledLineAndNumericValues() {
        List<String> lines = new ArrayList<>();
        List<LogLevel> levels = new ArrayList<>();
        Logger.attachSink((level, caption, data) -> {
            levels.add(level);
            lines.add(caption + ": " + data);
        });
        List<String> values = new ArrayList<>();
        Logger.attachValueSink((type, name, value, ts) -> values.add(name + "=" + value));

        ShadowShooter shadow = shadow(true);
        double v = solverVelocity(shadow);
        shadow.observe(POSE, PoseVelocity.zero(), 120, 72,
                CurrentShot.velocityAndHeading(v, 0));       // MATCH -> INFO
        shadow.observe(POSE, PoseVelocity.zero(), 120, 72,
                CurrentShot.velocityAndHeading(v - 50, 0));  // DIFF -> WARN

        assertEquals(2, lines.size(), lines.toString());
        assertTrue(lines.get(0).contains("Ballistics shadow: MATCH"), lines.get(0));
        assertTrue(lines.get(1).contains("DIFF"), lines.get(1));
        assertTrue(lines.get(1).contains("delta[v=+50.0"), lines.get(1));
        assertEquals(LogLevel.INFO, levels.get(0));
        assertEquals(LogLevel.WARN, levels.get(1));
        assertTrue(values.stream().anyMatch(
                s -> s.startsWith("ballistics/shadow/velocityDeltaInchesPerSecond=")),
                values.toString());
        assertTrue(values.stream().anyMatch(
                s -> s.startsWith("ballistics/shadow/leadOffsetInches=")),
                values.toString());
    }

    @Test
    void loggingDisabledStaysSilentButCounts() {
        List<String> lines = new ArrayList<>();
        Logger.attachLogger((caption, data, ts) -> lines.add(data));
        ShadowShooter shadow = shadow(false);
        shadow.observeDistance(96, CurrentShot.velocityOnly(1));
        assertTrue(lines.isEmpty());
        assertEquals(1, shadow.stats().comparisons());
    }
}
