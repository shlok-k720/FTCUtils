package com.rmsftc.utils.control.profile;

import java.util.ArrayList;
import java.util.List;

/**
 * A planned move: given a start state, a goal position, and limits
 * ({@link ProfileConstraints}), a profile says where the mechanism
 * should be at every instant on the way — position, velocity, and
 * acceleration — so a controller can follow a smooth setpoint instead
 * of jumping straight at the goal and slamming to a stop.
 *
 * <p>Two shapes are built in: {@link TrapezoidProfile} (accelerate at
 * the limit, cruise, decelerate — velocity over time looks like a
 * trapezoid) and {@link SCurveProfile} (the same idea with a jerk
 * limit, so acceleration ramps up and down smoothly). Plan one
 * directly, or through {@link ProfileType#create} when the shape is a
 * setting.
 *
 * <pre>
 * MotionProfile profile = new TrapezoidProfile(
 *         ProfileConstraints.of(2000, 8000),   // ticks/s, ticks/s^2
 *         ProfileState.atRest(0),              // start
 *         3000);                               // goal ticks
 * // in the loop, with seconds since the move started:
 * ProfileState setpoint = profile.calculate(elapsedSeconds);
 * </pre>
 *
 * <p>Profiles are immutable and safe to query from any thread.
 * {@link #calculate(double)} clamps time into the move: before the
 * start it returns the start state, after the end the goal state.
 * A moving start (non-zero start velocity, toward or away from the
 * goal, even too fast to stop at the goal) is planned correctly —
 * overshooting moves decelerate past the goal, stop, and come back.
 * The start state's acceleration is not carried into the plan (plans
 * begin at zero acceleration for S-curve, at the limit for trapezoid);
 * position and velocity are always continuous.
 */
public interface MotionProfile {

    /** The planned state {@code timeSeconds} into the move (clamped to the move). */
    ProfileState calculate(double timeSeconds);

    /** How long the whole move takes, in seconds. */
    double totalTimeSeconds();

    /** Whether {@code timeSeconds} is at or past the end of the move. */
    default boolean isFinished(double timeSeconds) {
        return timeSeconds >= totalTimeSeconds();
    }

    ProfileState getStartState();

    /** The state the move ends in (goal position, goal velocity, zero acceleration). */
    ProfileState getGoalState();

    ProfileConstraints getConstraints();

    ProfileType getType();

    /**
     * The whole move sampled every {@code dtSeconds} (plus the exact
     * end state) — for graphing, logging, or feeding a simulator.
     */
    default List<ProfileState> sample(double dtSeconds) {
        if (!Double.isFinite(dtSeconds) || dtSeconds <= 0.0) {
            throw new IllegalArgumentException("dtSeconds must be positive: " + dtSeconds);
        }
        List<ProfileState> states = new ArrayList<>();
        double total = totalTimeSeconds();
        for (double t = 0.0; t < total; t += dtSeconds) {
            states.add(calculate(t));
        }
        states.add(calculate(total));
        return states;
    }
}
