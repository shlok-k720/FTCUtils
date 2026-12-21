package com.rmsftc.utils.estimation.examples;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.estimation.KalmanPoseEstimator;
import com.rmsftc.utils.estimation.PoseEstimatorConfig;
import com.rmsftc.utils.estimation.PoseStdDevs;
import com.rmsftc.utils.estimation.VisionMeasurement;
import com.rmsftc.utils.estimation.VisionResult;
import com.rmsftc.utils.estimation.VisionSource;
import com.rmsftc.utils.math.Pose;

/**
 * Smallest useful pose-estimator wiring, in Java. Compile-checked by
 * the test build; not run as a test. In a real OpMode the odometry
 * pose comes from the Pinpoint localizer and the vision pose from
 * AprilTag/Limelight, already converted into the same field frame
 * (Pedro inches from the corner, heading radians CCW from +x).
 */
public final class PoseEstimatorExample {

    private final KalmanPoseEstimator estimator = new KalmanPoseEstimator(
            PoseEstimatorConfig.builder()
                    .visionStdDevs(PoseStdDevs.inchesAndDegrees(0.75, 2.0))
                    .gateThreshold(3.0)
                    .maxCorrectionInches(4.0)
                    .build(),
            new Pose(72, 72, 0));

    /** Call every loop with the latest Pinpoint pose. */
    public Pose loop(Pose pinpointPose) {
        estimator.updateOdometry(pinpointPose);
        return estimator.getEstimatedPose();
    }

    /** Call whenever a tag fix arrives, with its capture time. */
    public void onTagFix(Pose tagPose, long captureTimeNanos, double tagDistanceInches) {
        // Farther tags are noisier: trust them less.
        PoseStdDevs stdDevs = PoseStdDevs.inchesAndDegrees(
                0.5 + tagDistanceInches * 0.02, 2.0);
        VisionResult result = estimator.addVisionMeasurement(
                VisionMeasurement.builder(tagPose, captureTimeNanos)
                        .stdDevs(stdDevs)
                        .source(VisionSource.APRIL_TAG)
                        .build());
        if (!result.isAccepted()) {
            System.out.println("vision fix ignored: " + result);
        }
    }

    /** Fallback if vision misbehaves mid-match: pure odometry. */
    public void disableFusion() {
        estimator.setEnabled(false);
    }

    /** "I know where I am" button: snap to a known pose. */
    public void relocalize(Pose knownPose) {
        estimator.resetPose(knownPose);
    }

    public static void main(String[] args) {
        PoseEstimatorExample example = new PoseEstimatorExample();
        System.out.println(example.loop(new Pose(72, 72, 0)));
        example.onTagFix(new Pose(72.4, 71.8, 0.01),
                Clock.getInstance().nowNanos(), 36);
        System.out.println(example.loop(new Pose(73, 72, 0)));
    }
}
