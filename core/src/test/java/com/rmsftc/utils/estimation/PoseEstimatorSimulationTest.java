package com.rmsftc.utils.estimation;

import com.rmsftc.utils.math.Pose;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Simulated match: the robot drives a looping path for 30 s.
 * Odometry drifts (scale error + slow heading bias), vision fixes
 * arrive at 10 Hz with 80 ms latency and Gaussian noise, and every
 * ~7 s a wild outlier fix is thrown in. The fused estimate must end
 * up much closer to the truth than raw odometry, on average and at
 * the end.
 */
class PoseEstimatorSimulationTest {

    private static final long MS = 1_000_000L;

    @Test
    void fusedEstimateBeatsDriftingOdometry() {
        Random random = new Random(20373);
        PoseEstimatorConfig config = PoseEstimatorConfig.builder()
                .odometryStdDevs(new PoseStdDevs(0.05, 0.05, 0.03))
                .visionStdDevs(PoseStdDevs.inchesAndDegrees(0.6, 1.5))
                .initialStdDevs(PoseStdDevs.inchesAndDegrees(0.5, 2.0))
                .build();
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(config);

        double dt = 0.02;                 // 50 Hz loop
        int steps = 1500;                 // 30 s
        double trueX = 72, trueY = 72, trueHeading = 0;
        double odomX = 72, odomY = 72, odomHeading = 0;
        // Vision queue: fix captured now is delivered 80 ms later.
        double[][] pending = new double[steps + 1][];
        double fusedErrorSum = 0, odomErrorSum = 0;
        int samples = 0;

        estimator.updateOdometry(new Pose(odomX, odomY, odomHeading), 0);
        for (int step = 1; step <= steps; step++) {
            double t = step * dt;
            // Looping path: forward speed and turn rate vary smoothly.
            double speed = 18 + 10 * Math.sin(t * 0.5);
            double omega = 0.6 * Math.sin(t * 0.35);
            trueHeading += omega * dt;
            trueX += speed * Math.cos(trueHeading) * dt;
            trueY += speed * Math.sin(trueHeading) * dt;
            // Odometry: 3% scale error, heading bias, small noise.
            double odomSpeed = speed * 1.03 + random.nextGaussian() * 0.2;
            odomHeading += (omega + 0.004) * dt;
            odomX += odomSpeed * Math.cos(odomHeading) * dt;
            odomY += odomSpeed * Math.sin(odomHeading) * dt;

            long nowNanos = (long) (t * 1e9);
            estimator.updateOdometry(new Pose(odomX, odomY, odomHeading), nowNanos);

            // Capture a fix at 10 Hz; deliver it 4 steps (80 ms) later.
            if (step % 5 == 0) {
                boolean outlier = step % 350 == 0;
                pending[step] = new double[]{
                        trueX + random.nextGaussian() * 0.6 + (outlier ? 40 : 0),
                        trueY + random.nextGaussian() * 0.6 + (outlier ? -35 : 0),
                        trueHeading + random.nextGaussian() * Math.toRadians(1.5),
                        nowNanos};
            }
            if (step >= 4 && pending[step - 4] != null) {
                double[] fix = pending[step - 4];
                estimator.addVisionMeasurement(
                        new Pose(fix[0], fix[1], fix[2]), (long) fix[3]);
            }

            if (step > 250) { // skip the settle-in
                Pose estimate = estimator.getEstimatedPose();
                fusedErrorSum += Math.hypot(estimate.x() - trueX, estimate.y() - trueY);
                odomErrorSum += Math.hypot(odomX - trueX, odomY - trueY);
                samples++;
            }
        }

        double fusedMean = fusedErrorSum / samples;
        double odomMean = odomErrorSum / samples;
        Pose estimate = estimator.getEstimatedPose();
        double fusedFinal = Math.hypot(estimate.x() - trueX, estimate.y() - trueY);
        double odomFinal = Math.hypot(odomX - trueX, odomY - trueY);
        System.out.printf("sim: fused mean %.2f in, odom mean %.2f in, "
                        + "fused final %.2f in, odom final %.2f in, stats %s%n",
                fusedMean, odomMean, fusedFinal, odomFinal, estimator.getStats());
        assertTrue(odomMean > 2.0, "odometry should drift meaningfully, was " + odomMean);
        assertTrue(fusedMean < odomMean * 0.4,
                "fused mean error " + fusedMean + " should beat odometry " + odomMean);
        assertTrue(fusedFinal < 2.0, "fused final error was " + fusedFinal);
        assertTrue(estimator.getStats().rejectedOutlier() >= 3,
                "wild fixes should be gated out: " + estimator.getStats());
        assertTrue(estimator.getStats().accepted() > 200,
                "most fixes should be accepted: " + estimator.getStats());
    }

    @Test
    void disabledEstimatorMatchesOdometryExactlyInSim() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(
                PoseEstimatorConfig.builder().enabled(false).build());
        Random random = new Random(7);
        double x = 72, y = 72, heading = 0;
        estimator.updateOdometry(new Pose(x, y, heading), 0);
        for (int step = 1; step <= 200; step++) {
            heading += 0.01;
            x += Math.cos(heading) * 0.4 + random.nextGaussian() * 0.01;
            y += Math.sin(heading) * 0.4;
            estimator.updateOdometry(new Pose(x, y, heading), step * 20 * MS);
            estimator.addVisionMeasurement(new Pose(0, 0, 0), step * 20 * MS);
            Pose estimate = estimator.getEstimatedPose();
            assertTrue(Math.abs(estimate.x() - x) < 1e-9
                            && Math.abs(estimate.y() - y) < 1e-9,
                    "passthrough must be exact at step " + step);
        }
    }
}
