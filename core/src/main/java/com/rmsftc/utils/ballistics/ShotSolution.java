package com.rmsftc.utils.ballistics;

import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.AngleUnit;
import com.rmsftc.utils.math.units.basic.DistanceUnit;
import com.rmsftc.utils.math.units.basic.TimeUnit;

import java.util.Locale;

/**
 * One solved shot, immutable. Read it as: launch at
 * {@link #commandedVelocityInchesPerSecond()} and
 * {@link #commandedAngleDegrees()} with the robot pointing at
 * {@link #headingRadians()}, and vacuum physics puts the ball
 * through the target after {@link #timeOfFlightSeconds()}.
 *
 * <p>Two velocity/angle pairs, on purpose:
 * {@code requiredExitVelocity}/{@code launchAngle} are the physics
 * (what the ball must actually do), while
 * {@code commandedVelocity}/{@code commandedAngle} apply the
 * config's calibration scale/offset (what you tell the mechanism,
 * and what shadow mode compares against your current command). With
 * default calibration they are equal.
 *
 * <p>When {@link #feasible()} is false, {@link #reason()} says why.
 * Physically impossible shots have {@code NaN} velocity/angle/time
 * (there is no number to report); bound-violating shots keep their
 * numbers so you can see how far outside the mechanism range they
 * fell. Distance-only solves (no pose given) have {@code NaN}
 * heading and aim point. Always check {@code feasible()} before
 * driving anything from a solution — shadow mode exists so you do
 * not have to take that on faith.
 */
public final class ShotSolution {

    private final InfeasibilityReason reason;
    private final double distanceInches;
    private final double requiredExitVelocityInchesPerSecond;
    private final double commandedVelocityInchesPerSecond;
    private final double launchAngleDegrees;
    private final double commandedAngleDegrees;
    private final double headingRadians;
    private final double timeOfFlightSeconds;
    private final double apexHeightInches;
    private final double entryAngleDegrees;
    private final double aimPointXInches;
    private final double aimPointYInches;
    private final double leadOffsetInches;

    ShotSolution(InfeasibilityReason reason,
                 double distanceInches,
                 double requiredExitVelocityInchesPerSecond,
                 double commandedVelocityInchesPerSecond,
                 double launchAngleDegrees,
                 double commandedAngleDegrees,
                 double headingRadians,
                 double timeOfFlightSeconds,
                 double apexHeightInches,
                 double entryAngleDegrees,
                 double aimPointXInches,
                 double aimPointYInches,
                 double leadOffsetInches) {
        this.reason = reason;
        this.distanceInches = distanceInches;
        this.requiredExitVelocityInchesPerSecond = requiredExitVelocityInchesPerSecond;
        this.commandedVelocityInchesPerSecond = commandedVelocityInchesPerSecond;
        this.launchAngleDegrees = launchAngleDegrees;
        this.commandedAngleDegrees = commandedAngleDegrees;
        this.headingRadians = headingRadians;
        this.timeOfFlightSeconds = timeOfFlightSeconds;
        this.apexHeightInches = apexHeightInches;
        this.entryAngleDegrees = entryAngleDegrees;
        this.aimPointXInches = aimPointXInches;
        this.aimPointYInches = aimPointYInches;
        this.leadOffsetInches = leadOffsetInches;
    }

    /** True when the shot reaches and is inside every configured bound. */
    public boolean feasible() {
        return reason == InfeasibilityReason.NONE;
    }

    public InfeasibilityReason reason() {
        return reason;
    }

    /**
     * Horizontal distance from the launch point to the aim point,
     * inches. With lead this is the distance to the virtual target,
     * which is the distance the physics actually solved for.
     */
    public double distanceInches() {
        return distanceInches;
    }

    /** Typed-unit form of {@link #distanceInches()}. */
    public NumericalValue<DistanceUnit> distance() {
        return DistanceUnit.INCH.of(distanceInches);
    }

    /** Exit speed the ball needs, inches/sec (physics, pre-calibration). */
    public double requiredExitVelocityInchesPerSecond() {
        return requiredExitVelocityInchesPerSecond;
    }

    /** What to command: required exit velocity times the config's scale. */
    public double commandedVelocityInchesPerSecond() {
        return commandedVelocityInchesPerSecond;
    }

    /** Launch angle the ball needs, degrees above horizontal (physics). */
    public double launchAngleDegrees() {
        return launchAngleDegrees;
    }

    public double launchAngleRadians() {
        return Math.toRadians(launchAngleDegrees);
    }

    /** Typed-unit form of {@link #launchAngleDegrees()}. */
    public NumericalValue<AngleUnit> launchAngle() {
        return AngleUnit.DEGREE.of(launchAngleDegrees);
    }

    /** What to command: launch angle plus the config's angle offset, degrees. */
    public double commandedAngleDegrees() {
        return commandedAngleDegrees;
    }

    /**
     * Field-frame heading the robot must point at, radians CCW from
     * +x, shooter mount offset already subtracted. {@code NaN} for
     * distance-only solves.
     */
    public double headingRadians() {
        return headingRadians;
    }

    public double headingDegrees() {
        return Math.toDegrees(headingRadians);
    }

    /** Seconds from launch until the ball reaches the target point. */
    public double timeOfFlightSeconds() {
        return timeOfFlightSeconds;
    }

    /** Typed-unit form of {@link #timeOfFlightSeconds()}. */
    public NumericalValue<TimeUnit> timeOfFlight() {
        return TimeUnit.SECOND.of(timeOfFlightSeconds);
    }

    /** Highest point of the flight, inches above the floor. */
    public double apexHeightInches() {
        return apexHeightInches;
    }

    /**
     * Descent angle at the target, degrees below horizontal.
     * Positive means falling into the goal; negative means the ball
     * is still rising when it arrives (close, high target).
     */
    public double entryAngleDegrees() {
        return entryAngleDegrees;
    }

    /** Virtual-target aim point, field inches. {@code NaN} if distance-only. */
    public double aimPointXInches() {
        return aimPointXInches;
    }

    public double aimPointYInches() {
        return aimPointYInches;
    }

    /**
     * How far lead moved the aim point away from the real target,
     * inches. Zero when stationary; grows with robot speed and time
     * of flight. {@code NaN} for distance-only solves.
     */
    public double leadOffsetInches() {
        return leadOffsetInches;
    }

    @Override
    public String toString() {
        if (!feasible() && Double.isNaN(commandedVelocityInchesPerSecond)) {
            return String.format(Locale.ROOT,
                    "ShotSolution[infeasible %s, distance=%.1f in]",
                    reason, distanceInches);
        }
        return String.format(Locale.ROOT,
                "ShotSolution[%s, distance=%.1f in, velocity=%.1f in/s "
                        + "(exit %.1f), angle=%.1f deg, heading=%.1f deg, "
                        + "tof=%.2f s, apex=%.1f in, entry=%.1f deg, lead=%.1f in]",
                feasible() ? "feasible" : "infeasible " + reason,
                distanceInches, commandedVelocityInchesPerSecond,
                requiredExitVelocityInchesPerSecond, commandedAngleDegrees,
                headingDegrees(), timeOfFlightSeconds, apexHeightInches,
                entryAngleDegrees, leadOffsetInches);
    }
}
