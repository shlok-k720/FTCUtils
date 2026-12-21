package com.rmsftc.utils.ballistics;

/**
 * Which of the two launch angles that reach a target at a fixed
 * velocity to prefer. At a given speed most targets can be hit two
 * ways: flat and fast ({@link #LOW}) or lobbed ({@link #HIGH}).
 * Low arc arrives sooner and is less wind/drag sensitive; high arc
 * clears obstacles and drops steeply into a goal. At the maximum
 * range for the speed the two arcs meet and both give that angle.
 */
public enum Arc {
    /** The flatter of the two solutions. */
    LOW,
    /** The steeper, lobbed solution. */
    HIGH
}
