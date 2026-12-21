package com.rmsftc.utils.control.profile;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Shared machinery for the built-in profiles: a plan is a list of
 * segments, each with constant jerk (how fast acceleration changes).
 * A trapezoid segment has zero jerk and constant acceleration; an
 * S-curve segment ramps acceleration. Integrating a segment is exact
 * polynomial math, so sampled states never drift from the plan.
 */
abstract class SegmentProfile implements MotionProfile {

    /**
     * One constant-jerk piece of a plan, in the profile's own
     * coordinates. {@code acceleration} is the acceleration at the
     * segment's start — carried explicitly because a trapezoid plan
     * steps acceleration between segments.
     */
    static final class Segment {
        final double duration;
        final double acceleration;
        final double jerk;

        Segment(double duration, double acceleration, double jerk) {
            this.duration = duration;
            this.acceleration = acceleration;
            this.jerk = jerk;
        }
    }

    private final ProfileConstraints constraints;
    private final ProfileState start;
    private final ProfileState goal;
    private final List<Segment> segments;
    private final List<ProfileState> segmentStarts;
    private final List<Double> segmentStartTimes;
    private final double totalTime;

    /** Plans the move, then precomputes every segment's start state. */
    SegmentProfile(ProfileType type, ProfileConstraints constraints, ProfileState start,
                   double goalPosition, double goalVelocity) {
        this.constraints = Objects.requireNonNull(constraints, "constraints");
        this.start = Objects.requireNonNull(start, "start");
        if (!Double.isFinite(goalPosition) || !Double.isFinite(goalVelocity)) {
            throw new IllegalArgumentException("goal must be finite: "
                    + goalPosition + ", " + goalVelocity);
        }
        this.goal = new ProfileState(goalPosition, goalVelocity, 0.0);
        this.segments = ProfilePlanner.plan(type, constraints, start, goalPosition,
                goalVelocity);
        this.segmentStarts = new ArrayList<>();
        this.segmentStartTimes = new ArrayList<>();
        ProfileState state = start;
        double time = 0.0;
        for (Segment segment : segments) {
            state = state.withAcceleration(segment.acceleration);
            segmentStarts.add(state);
            segmentStartTimes.add(time);
            state = integrate(state, segment.jerk, segment.duration);
            time += segment.duration;
        }
        this.totalTime = time;
    }

    /** Exact state after {@code dt} seconds of constant {@code jerk}. */
    static ProfileState integrate(ProfileState state, double jerk, double dt) {
        double acceleration = state.acceleration + jerk * dt;
        double velocity = state.velocity + state.acceleration * dt + 0.5 * jerk * dt * dt;
        double position = state.position + state.velocity * dt
                + 0.5 * state.acceleration * dt * dt + jerk * dt * dt * dt / 6.0;
        return new ProfileState(position, velocity, acceleration);
    }

    @Override public ProfileState calculate(double timeSeconds) {
        if (Double.isNaN(timeSeconds) || timeSeconds <= 0.0) {
            return segmentStarts.isEmpty()
                    ? goal : segmentStarts.get(0);
        }
        if (timeSeconds >= totalTime) {
            return goal;
        }
        int index = segmentStarts.size() - 1;
        while (index > 0 && segmentStartTimes.get(index) > timeSeconds) {
            index--;
        }
        double dt = timeSeconds - segmentStartTimes.get(index);
        return integrate(segmentStarts.get(index), segments.get(index).jerk, dt);
    }

    @Override public double totalTimeSeconds() { return totalTime; }
    @Override public ProfileState getStartState() { return start; }
    @Override public ProfileState getGoalState() { return goal; }
    @Override public ProfileConstraints getConstraints() { return constraints; }
}
