/**
 * Pose estimation: fusing continuous odometry with intermittent
 * absolute vision fixes (AprilTag / Limelight), following the WPILib
 * pose-estimator pattern.
 *
 * <p>Plain words for the jargon used in this package:
 * <ul>
 *   <li><b>Odometry</b> — a pose that updates every loop from wheel /
 *       Pinpoint encoders. Smooth and always available, but it drifts:
 *       small errors add up over a match.</li>
 *   <li><b>Vision fix</b> — an absolute pose from a camera seeing an
 *       AprilTag. It does not drift, but it arrives late, noisily, and
 *       only sometimes.</li>
 *   <li><b>Standard deviation (std dev)</b> — how wrong a number
 *       typically is. Small std dev = trust it more. The estimator
 *       keeps one per axis (x, y, heading) for odometry and for vision
 *       and blends the two in proportion to that trust (a diagonal
 *       Kalman filter: each axis is filtered on its own).</li>
 *   <li><b>Innovation</b> — the gap between a vision fix and what the
 *       estimator believed at the moment the picture was taken. A huge
 *       innovation usually means a bad tag read, so fixes past a gate
 *       (see {@link com.rmsftc.utils.estimation.PoseEstimatorConfig})
 *       are rejected instead of yanking the pose.</li>
 * </ul>
 *
 * <p><b>Coordinate frame.</b> Every pose fed in or read out must live in
 * one shared field frame — the estimator does not convert frames for
 * you. The intended frame is Pedro Pathing's: x and y in inches from
 * the field corner (0..144 on a full field), heading in radians,
 * counter-clockwise from the +x axis. AprilTag poses from the FTC SDK
 * or a Limelight are usually center-origin, so convert them into your
 * odometry frame <em>before</em> handing them over. Headings may be
 * given in any range; differences are always wrapped to [-pi, pi), so
 * a fix at 359 degrees and an estimate at 1 degree differ by 2 degrees,
 * not 358.
 *
 * <p><b>Fallback.</b> The estimator can be disabled at any time
 * ({@code setEnabled(false)}): the output then passes odometry through
 * untouched and vision fixes are ignored. A hard reset
 * ({@code resetPose} / {@code resetToVision}) snaps the estimate to a
 * known pose, bypassing the gate and the correction clamp. Ordinary
 * vision corrections are clamped per update, so one accepted fix can
 * never move the pose by more than the configured amount.
 */
package com.rmsftc.utils.estimation;
