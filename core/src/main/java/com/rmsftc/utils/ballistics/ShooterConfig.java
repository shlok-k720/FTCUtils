package com.rmsftc.utils.ballistics;

import com.rmsftc.utils.math.units.NumericalValue;
import com.rmsftc.utils.math.units.basic.AngleUnit;
import com.rmsftc.utils.math.units.basic.DistanceUnit;

import java.util.Objects;

/**
 * Everything about <em>your</em> shooter and target that the solver
 * cannot know: heights, the fixed launch angle, where the ball
 * leaves relative to the robot center, mechanism bounds, and the
 * calibration fudge factors that absorb what vacuum physics leaves
 * out (drag, wheel slip). Immutable; build with {@link #builder()}.
 *
 * <p>How the numbers are used, in plain words:
 * <ul>
 *   <li><b>Launch / target height</b> — height of the ball's exit
 *       point and of the point you want it to pass through (goal
 *       center), inches above the floor. Only their difference
 *       matters to the physics; apex is reported above the floor.</li>
 *   <li><b>Fixed launch angle</b> — the angle a no-hood shooter
 *       always launches at, used by the solve-for-velocity calls.
 *       Measure the <em>ball's</em> angle (slow-motion video), not
 *       the ramp's: they differ.</li>
 *   <li><b>Launch offset</b> — where the ball leaves relative to the
 *       robot center, inches forward / left in the robot frame. The
 *       solver measures distance and heading from there, and adds
 *       the swing velocity of that point when the robot rotates.</li>
 *   <li><b>Shooter heading offset</b> — degrees the shooter points
 *       away from robot-forward (0 for a forward shooter, 180 for a
 *       rear shooter). The solved heading is where the <em>robot</em>
 *       must point, offset already subtracted.</li>
 *   <li><b>Velocity scale / angle offset</b> — calibration. The
 *       physics produces a required exit velocity and angle; what
 *       you must <em>command</em> is
 *       {@code commandedVelocity = requiredExitVelocity * velocityScale}
 *       and {@code commandedAngle = launchAngle + angleOffset}.
 *       Start at 1.0 / 0, run shadow mode against shots that score,
 *       and set the scale to the ratio your current code commands
 *       over what the solver asks for. A scale above 1 is normal:
 *       it is paying for drag and slip.</li>
 *   <li><b>Bounds</b> — the commanded velocity/angle range your
 *       mechanism can actually do. Solutions outside come back
 *       infeasible with a typed reason, numbers intact, never
 *       clamped into a miss.</li>
 * </ul>
 */
public final class ShooterConfig {

    /** Standard gravity in inches/sec^2 (9.80665 m/s^2). */
    public static final double STANDARD_GRAVITY_INCHES_PER_SECOND_SQUARED = 386.0886;

    private final double gravityInchesPerSecondSquared;
    private final double launchHeightInches;
    private final double targetHeightInches;
    private final double fixedLaunchAngleDegrees;
    private final double launchOffsetForwardInches;
    private final double launchOffsetLeftInches;
    private final double shooterHeadingOffsetDegrees;
    private final double velocityScale;
    private final double angleOffsetDegrees;
    private final double minCommandedVelocityInchesPerSecond;
    private final double maxCommandedVelocityInchesPerSecond;
    private final double minCommandedAngleDegrees;
    private final double maxCommandedAngleDegrees;

    private ShooterConfig(Builder builder) {
        this.gravityInchesPerSecondSquared = builder.gravityInchesPerSecondSquared;
        this.launchHeightInches = builder.launchHeightInches;
        this.targetHeightInches = builder.targetHeightInches;
        this.fixedLaunchAngleDegrees = builder.fixedLaunchAngleDegrees;
        this.launchOffsetForwardInches = builder.launchOffsetForwardInches;
        this.launchOffsetLeftInches = builder.launchOffsetLeftInches;
        this.shooterHeadingOffsetDegrees = builder.shooterHeadingOffsetDegrees;
        this.velocityScale = builder.velocityScale;
        this.angleOffsetDegrees = builder.angleOffsetDegrees;
        this.minCommandedVelocityInchesPerSecond =
                builder.minCommandedVelocityInchesPerSecond;
        this.maxCommandedVelocityInchesPerSecond =
                builder.maxCommandedVelocityInchesPerSecond;
        this.minCommandedAngleDegrees = builder.minCommandedAngleDegrees;
        this.maxCommandedAngleDegrees = builder.maxCommandedAngleDegrees;
    }

    /** Defaults: 45-degree fixed angle, floor-level launch and target, no bounds. */
    public static ShooterConfig defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public double gravityInchesPerSecondSquared() {
        return gravityInchesPerSecondSquared;
    }

    public double launchHeightInches() {
        return launchHeightInches;
    }

    public double targetHeightInches() {
        return targetHeightInches;
    }

    /** Target height minus launch height: the rise the shot must make. */
    public double heightDifferenceInches() {
        return targetHeightInches - launchHeightInches;
    }

    public double fixedLaunchAngleDegrees() {
        return fixedLaunchAngleDegrees;
    }

    public double launchOffsetForwardInches() {
        return launchOffsetForwardInches;
    }

    public double launchOffsetLeftInches() {
        return launchOffsetLeftInches;
    }

    public double shooterHeadingOffsetDegrees() {
        return shooterHeadingOffsetDegrees;
    }

    public double velocityScale() {
        return velocityScale;
    }

    public double angleOffsetDegrees() {
        return angleOffsetDegrees;
    }

    public double minCommandedVelocityInchesPerSecond() {
        return minCommandedVelocityInchesPerSecond;
    }

    public double maxCommandedVelocityInchesPerSecond() {
        return maxCommandedVelocityInchesPerSecond;
    }

    public double minCommandedAngleDegrees() {
        return minCommandedAngleDegrees;
    }

    public double maxCommandedAngleDegrees() {
        return maxCommandedAngleDegrees;
    }

    public static final class Builder {
        private double gravityInchesPerSecondSquared =
                STANDARD_GRAVITY_INCHES_PER_SECOND_SQUARED;
        private double launchHeightInches = 0.0;
        private double targetHeightInches = 0.0;
        private double fixedLaunchAngleDegrees = 45.0;
        private double launchOffsetForwardInches = 0.0;
        private double launchOffsetLeftInches = 0.0;
        private double shooterHeadingOffsetDegrees = 0.0;
        private double velocityScale = 1.0;
        private double angleOffsetDegrees = 0.0;
        private double minCommandedVelocityInchesPerSecond = 0.0;
        private double maxCommandedVelocityInchesPerSecond = Double.POSITIVE_INFINITY;
        private double minCommandedAngleDegrees = 0.0;
        private double maxCommandedAngleDegrees = 90.0;

        private Builder() {
        }

        public Builder gravityInchesPerSecondSquared(double gravity) {
            requirePositiveFinite(gravity, "gravityInchesPerSecondSquared");
            this.gravityInchesPerSecondSquared = gravity;
            return this;
        }

        public Builder launchHeightInches(double inches) {
            requireFinite(inches, "launchHeightInches");
            this.launchHeightInches = inches;
            return this;
        }

        /** Typed-unit form of {@link #launchHeightInches(double)}. */
        public Builder launchHeight(NumericalValue<DistanceUnit> height) {
            return launchHeightInches(toInches(height, "launchHeight"));
        }

        public Builder targetHeightInches(double inches) {
            requireFinite(inches, "targetHeightInches");
            this.targetHeightInches = inches;
            return this;
        }

        /** Typed-unit form of {@link #targetHeightInches(double)}. */
        public Builder targetHeight(NumericalValue<DistanceUnit> height) {
            return targetHeightInches(toInches(height, "targetHeight"));
        }

        /** Both heights at once, inches above the floor. */
        public Builder heightsInches(double launchInches, double targetInches) {
            return launchHeightInches(launchInches).targetHeightInches(targetInches);
        }

        public Builder fixedLaunchAngleDegrees(double degrees) {
            requireLaunchAngle(degrees, "fixedLaunchAngleDegrees");
            this.fixedLaunchAngleDegrees = degrees;
            return this;
        }

        /** Typed-unit form of {@link #fixedLaunchAngleDegrees(double)}. */
        public Builder fixedLaunchAngle(NumericalValue<AngleUnit> angle) {
            return fixedLaunchAngleDegrees(toDegrees(angle, "fixedLaunchAngle"));
        }

        /** Exit point relative to robot center: inches forward, inches left. */
        public Builder launchOffsetInches(double forwardInches, double leftInches) {
            requireFinite(forwardInches, "launchOffsetForwardInches");
            requireFinite(leftInches, "launchOffsetLeftInches");
            this.launchOffsetForwardInches = forwardInches;
            this.launchOffsetLeftInches = leftInches;
            return this;
        }

        public Builder shooterHeadingOffsetDegrees(double degrees) {
            requireFinite(degrees, "shooterHeadingOffsetDegrees");
            this.shooterHeadingOffsetDegrees = degrees;
            return this;
        }

        /** Commanded velocity = required exit velocity times this. Must be &gt; 0. */
        public Builder velocityScale(double scale) {
            requirePositiveFinite(scale, "velocityScale");
            this.velocityScale = scale;
            return this;
        }

        /** Commanded angle = physics launch angle plus this, degrees. */
        public Builder angleOffsetDegrees(double degrees) {
            requireFinite(degrees, "angleOffsetDegrees");
            this.angleOffsetDegrees = degrees;
            return this;
        }

        /** Mechanism velocity bounds, commanded inches/sec. Max may be +infinity. */
        public Builder commandedVelocityBoundsInchesPerSecond(double min, double max) {
            requireFinite(min, "minCommandedVelocityInchesPerSecond");
            if (min < 0.0 || Double.isNaN(max) || max < min) {
                throw new IllegalArgumentException(
                        "velocity bounds must satisfy 0 <= min <= max, was "
                                + min + ".." + max);
            }
            this.minCommandedVelocityInchesPerSecond = min;
            this.maxCommandedVelocityInchesPerSecond = max;
            return this;
        }

        /** Mechanism angle bounds, commanded degrees. */
        public Builder commandedAngleBoundsDegrees(double min, double max) {
            requireFinite(min, "minCommandedAngleDegrees");
            requireFinite(max, "maxCommandedAngleDegrees");
            if (max < min) {
                throw new IllegalArgumentException(
                        "angle bounds must satisfy min <= max, was " + min + ".." + max);
            }
            this.minCommandedAngleDegrees = min;
            this.maxCommandedAngleDegrees = max;
            return this;
        }

        public ShooterConfig build() {
            return new ShooterConfig(this);
        }

        private static double toInches(NumericalValue<DistanceUnit> value, String what) {
            Objects.requireNonNull(value, what);
            return value.convertTo(DistanceUnit.INCH).getValue();
        }

        private static double toDegrees(NumericalValue<AngleUnit> value, String what) {
            Objects.requireNonNull(value, what);
            return value.convertTo(AngleUnit.DEGREE).getValue();
        }

        private static void requireFinite(double value, String what) {
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException(what + " must be finite, was " + value);
            }
        }

        private static void requirePositiveFinite(double value, String what) {
            if (!Double.isFinite(value) || value <= 0.0) {
                throw new IllegalArgumentException(
                        what + " must be positive and finite, was " + value);
            }
        }

        private static void requireLaunchAngle(double degrees, String what) {
            if (!Double.isFinite(degrees) || degrees <= 0.0 || degrees >= 90.0) {
                throw new IllegalArgumentException(
                        what + " must be in (0, 90) degrees, was " + degrees);
            }
        }
    }
}
