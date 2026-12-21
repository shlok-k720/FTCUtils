/**
 * Shooter ballistics: work out how fast, and at what angle and
 * heading, to launch a ball so it lands on a target — including
 * while the robot is moving — and a <b>shadow mode</b> for trying
 * the solver next to the shot code you already trust before it is
 * allowed to drive anything.
 *
 * <p>Plain words for the jargon used in this package:
 * <ul>
 *   <li><b>Exit velocity</b> — how fast the ball leaves the shooter,
 *       in inches per second. This is what the physics needs. It is
 *       <em>not</em> flywheel RPM or ticks/sec: convert with your
 *       wheel circumference and an efficiency factor (the ball
 *       leaves slower than the wheel surface), or fold the whole
 *       conversion into {@link com.rmsftc.utils.ballistics.ShooterConfig}'s
 *       velocity scale and compare in commanded units.</li>
 *   <li><b>Launch angle</b> — how steeply the ball leaves, measured
 *       up from horizontal. A fixed shooter (no hood) has one launch
 *       angle, so the solver varies velocity; an adjustable hood can
 *       instead fix the velocity and solve for the angle.</li>
 *   <li><b>Lead</b> — aiming where the shot will <em>effectively</em>
 *       go, not where the target is now. A ball launched from a
 *       moving robot keeps the robot's velocity, so while driving
 *       sideways the shot drifts sideways with you. The solver
 *       compensates by aiming at a <b>virtual target</b>: the real
 *       target shifted against the robot's motion by
 *       {@code robotVelocity * timeOfFlight} (and with a moving
 *       target's motion, if you give one). Because the time of
 *       flight depends on the aim point and the aim point depends on
 *       the time of flight, the solver iterates until they agree.</li>
 *   <li><b>Shadow mode</b> — the solver runs every loop and its
 *       answer is compared with what your current code is actually
 *       commanding; the difference (the <b>delta</b>) is logged, and
 *       <em>nothing is driven</em>. {@link
 *       com.rmsftc.utils.ballistics.ShadowShooter} has no actuator
 *       type anywhere in its API and its {@code passThrough} returns
 *       your current command unchanged, so it cannot move a motor
 *       even by accident. Run it for a practice session: if the
 *       deltas stay small where your current shots score, the solver
 *       agrees with reality; where they grow, one of the two models
 *       is wrong and the log says by how much, before you trust
 *       either.</li>
 * </ul>
 *
 * <p><b>Model limits, stated plainly.</b> The solver is vacuum
 * projectile physics: gravity only, no air drag, no spin/Magnus
 * effect, ball treated as a point launched from one point. Light
 * foam balls drag noticeably, so expect the raw exit velocity to
 * undershoot at long range. That is what shadow mode is for:
 * measure the delta against shots that score, then absorb the
 * systematic part into the config's velocity scale (and angle
 * offset) instead of pretending the model is exact. A solution that
 * cannot physically reach, or that falls outside the velocity/angle
 * bounds you configure, comes back {@code feasible() == false} with
 * a typed reason — the solver never silently clamps to a shot that
 * misses.
 *
 * <p><b>Coordinate frame.</b> Poses and velocities use the same
 * field frame as the estimation package: Pedro inches from the
 * field corner, heading radians counter-clockwise from +x, robot
 * velocity in field-frame inches/second (a {@link
 * com.rmsftc.utils.estimation.PoseVelocity}, e.g. from a pose
 * estimator). Distances and heights are inches, velocities inches
 * per second, angles degrees at the API surface unless a name says
 * radians. Typed-unit overloads/accessors exist where the library's
 * unit family fits (distance, angle, time); there is no linear
 * velocity unit type yet — {@code VelocityUnit} is rotational
 * (ticks/sec, RPM) — so linear velocity stays plainly-named
 * {@code ...InchesPerSecond} doubles rather than a wrong type.
 */
package com.rmsftc.utils.ballistics;
