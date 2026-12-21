package com.rmsftc.utils.control.profile;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns (start, goal, limits) into constant-jerk segments.
 *
 * <p>Planning happens in a "direction frame" where the goal is always
 * ahead (distance &ge; 0), then segment accelerations/jerks are
 * flipped back into real coordinates. The awkward cases are handled
 * by composition — plan a first piece, then plan the rest from where
 * that piece ends:
 * <ul>
 *   <li>moving away from the goal: slow to a stop, then plan normally;</li>
 *   <li>moving toward the goal too fast to stop there: decelerate
 *       past it, stop, and come back;</li>
 *   <li>starting faster than the velocity limit: decelerate to the
 *       limit first (the limit caps planned speed, it cannot undo
 *       speed the mechanism already has).</li>
 * </ul>
 * A goal velocity that cannot be reached in the distance available
 * (or that points away from the goal, or exceeds the velocity limit)
 * throws instead of silently planning a different move.
 */
final class ProfilePlanner {
    private static final double EPS = 1e-9;

    private ProfilePlanner() {}

    static List<SegmentProfile.Segment> plan(ProfileType type, ProfileConstraints constraints,
                                             ProfileState start, double goalPosition,
                                             double goalVelocity) {
        if (type == ProfileType.S_CURVE
                && !Double.isFinite(constraints.getMaxJerk())) {
            throw new IllegalArgumentException(
                    "S-curve profile needs a finite maxJerk in its constraints; "
                            + "use ProfileConstraints.of(maxVelocity, maxAcceleration, maxJerk)");
        }
        List<SegmentProfile.Segment> segments = new ArrayList<>();
        planInto(type, constraints, start.position, start.velocity,
                goalPosition, goalVelocity, segments, 0);
        return segments;
    }

    private static void planInto(ProfileType type, ProfileConstraints c,
                                 double position, double velocity,
                                 double goalPosition, double goalVelocity,
                                 List<SegmentProfile.Segment> out, int depth) {
        if (depth > 8) {
            throw new IllegalStateException("profile planning did not converge");
        }
        double distance = goalPosition - position;
        double direction = distance != 0.0 ? Math.signum(distance)
                : (velocity != 0.0 ? Math.signum(velocity) : 1.0);
        double d = Math.abs(distance);          // distance ahead, >= 0
        double v0 = direction * velocity;       // start velocity, ahead-positive
        double vg = direction * goalVelocity;   // goal velocity, ahead-positive
        double vmax = c.getMaxVelocity();

        if (vg < -EPS) {
            throw new IllegalArgumentException(
                    "goal velocity points away from the goal: " + goalVelocity);
        }
        if (vg > vmax + EPS) {
            throw new IllegalArgumentException("goal velocity " + goalVelocity
                    + " exceeds maxVelocity " + vmax);
        }
        vg = Math.max(0.0, vg);

        if (d <= EPS && Math.abs(v0) <= EPS && vg <= EPS) {
            return; // already there, at rest: empty plan
        }

        // Moving away: brake to a stop, then plan from there.
        if (v0 < -EPS) {
            List<SegmentProfile.Segment> brake =
                    velocityChange(type, c, direction, v0, 0.0);
            out.addAll(brake);
            double stoppedAt = position + direction * phaseDistance(type, c, v0, 0.0);
            planInto(type, c, stoppedAt, 0.0, goalPosition, goalVelocity, out, depth + 1);
            return;
        }
        v0 = Math.max(0.0, v0);

        double peak = peakVelocity(type, c, v0, vg, d);
        if (peak >= Math.max(v0, vg) - EPS) {
            peak = Math.max(peak, Math.max(v0, vg));
            double accelDistance = phaseDistance(type, c, v0, peak);
            double decelDistance = phaseDistance(type, c, peak, vg);
            double cruiseDistance = Math.max(0.0, d - accelDistance - decelDistance);
            out.addAll(velocityChange(type, c, direction, v0, peak));
            if (cruiseDistance > EPS && peak > EPS) {
                out.add(new SegmentProfile.Segment(cruiseDistance / peak, 0.0, 0.0));
            }
            out.addAll(velocityChange(type, c, direction, peak, vg));
            return;
        }

        // No peak velocity works: either already faster than the limit
        // (decelerate through it), too fast to stop at the goal
        // (overshoot and return), or the goal velocity is unreachable.
        if (v0 > vmax + EPS) {
            double toLimit = phaseDistance(type, c, v0, vmax);
            double limitToGoal = phaseDistance(type, c, vmax, vg);
            if (toLimit + limitToGoal <= d + EPS) {
                out.addAll(velocityChange(type, c, direction, v0, vmax));
                double cruise = d - toLimit - limitToGoal;
                if (cruise > EPS) {
                    out.add(new SegmentProfile.Segment(cruise / vmax, 0.0, 0.0));
                }
                out.addAll(velocityChange(type, c, direction, vmax, vg));
                return;
            }
        }
        if (v0 >= vg && phaseDistance(type, c, v0, vg) <= d + EPS && vg > EPS) {
            // Decelerate straight to the goal velocity, then cruise at it.
            double decel = phaseDistance(type, c, v0, vg);
            out.addAll(velocityChange(type, c, direction, v0, vg));
            if (d - decel > EPS) {
                out.add(new SegmentProfile.Segment((d - decel) / vg, 0.0, 0.0));
            }
            return;
        }
        if (vg <= EPS && v0 > EPS) {
            // Too fast to stop at the goal: stop past it, come back.
            out.addAll(velocityChange(type, c, direction, v0, 0.0));
            double stoppedAt = position + direction * phaseDistance(type, c, v0, 0.0);
            planInto(type, c, stoppedAt, 0.0, goalPosition, 0.0, out, depth + 1);
            return;
        }
        throw new IllegalArgumentException("goal velocity " + goalVelocity
                + " cannot be reached in distance " + distance
                + " under these constraints; lower the goal velocity or start farther away");
    }

    /**
     * Highest velocity the plan reaches. Trapezoid: closed form.
     * S-curve: the distance of the two velocity-change phases grows
     * monotonically with peak velocity, so bisect for the peak whose
     * phases exactly fill the distance (capped at the limit, where
     * the leftover distance becomes cruise).
     */
    private static double peakVelocity(ProfileType type, ProfileConstraints c,
                                       double v0, double vg, double d) {
        double vmax = c.getMaxVelocity();
        if (type == ProfileType.TRAPEZOID) {
            double a = c.getMaxAcceleration();
            double peak = Math.sqrt(Math.max(0.0, a * d + 0.5 * (v0 * v0 + vg * vg)));
            return Math.min(vmax, peak);
        }
        double lo = Math.max(v0, vg);
        if (lo > vmax) return vmax; // starting over the limit; handled by caller
        if (phaseDistance(type, c, v0, vmax) + phaseDistance(type, c, vmax, vg) <= d) {
            return vmax;
        }
        if (phaseDistance(type, c, v0, lo) + phaseDistance(type, c, lo, vg) > d) {
            return lo - 1.0; // signal: no feasible peak
        }
        double hi = vmax;
        for (int i = 0; i < 80; i++) {
            double mid = 0.5 * (lo + hi);
            double needed = phaseDistance(type, c, v0, mid)
                    + phaseDistance(type, c, mid, vg);
            if (needed < d) lo = mid; else hi = mid;
        }
        return 0.5 * (lo + hi);
    }

    /** Distance covered while velocity changes {@code va -> vb} (direction frame). */
    private static double phaseDistance(ProfileType type, ProfileConstraints c,
                                        double va, double vb) {
        return 0.5 * (va + vb) * phaseDuration(type, c, va, vb);
    }

    private static double phaseDuration(ProfileType type, ProfileConstraints c,
                                        double va, double vb) {
        double dv = Math.abs(vb - va);
        if (dv <= EPS) return 0.0;
        double amax = c.getMaxAcceleration();
        if (type == ProfileType.TRAPEZOID) {
            return dv / amax;
        }
        double jmax = c.getMaxJerk();
        if (dv >= amax * amax / jmax) {
            return dv / amax + amax / jmax; // reaches max acceleration
        }
        return 2.0 * Math.sqrt(dv / jmax);  // triangular acceleration
    }

    /**
     * Segments changing velocity {@code va -> vb} in the direction
     * frame, flipped into real coordinates by {@code direction}.
     * Acceleration starts and ends at zero for S-curve; trapezoid
     * holds the limit (signed) for the whole phase.
     */
    private static List<SegmentProfile.Segment> velocityChange(
            ProfileType type, ProfileConstraints c, double direction, double va, double vb) {
        List<SegmentProfile.Segment> segments = new ArrayList<>();
        double dv = vb - va;
        if (Math.abs(dv) <= EPS) return segments;
        double sign = Math.signum(dv);
        double amax = c.getMaxAcceleration();
        if (type == ProfileType.TRAPEZOID) {
            segments.add(new SegmentProfile.Segment(
                    Math.abs(dv) / amax, direction * sign * amax, 0.0));
            return segments;
        }
        double jmax = c.getMaxJerk();
        double jerkTime;
        double constTime;
        if (Math.abs(dv) >= amax * amax / jmax) {
            jerkTime = amax / jmax;
            constTime = Math.abs(dv) / amax - amax / jmax;
        } else {
            jerkTime = Math.sqrt(Math.abs(dv) / jmax);
            constTime = 0.0;
        }
        double peakAccel = sign * jmax * jerkTime;
        segments.add(new SegmentProfile.Segment(
                jerkTime, 0.0, direction * sign * jmax));
        if (constTime > EPS) {
            segments.add(new SegmentProfile.Segment(
                    constTime, direction * peakAccel, 0.0));
        }
        segments.add(new SegmentProfile.Segment(
                jerkTime, direction * peakAccel, -direction * sign * jmax));
        return segments;
    }
}
