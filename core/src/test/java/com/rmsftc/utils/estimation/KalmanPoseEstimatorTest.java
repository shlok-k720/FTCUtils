package com.rmsftc.utils.estimation;

import com.rmsftc.utils.math.Pose;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KalmanPoseEstimatorTest {

    private static final long MS = 1_000_000L;

    private static PoseEstimatorConfig trustingVision() {
        return PoseEstimatorConfig.builder()
                .visionStdDevs(PoseStdDevs.inchesAndDegrees(0.5, 1.0))
                .initialStdDevs(PoseStdDevs.inchesAndDegrees(1.0, 5.0))
                .build();
    }

    @Test
    void firstOdometryPoseBecomesEstimateByDefault() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator();
        estimator.updateOdometry(new Pose(72, 72, 0.5), 0);
        assertEquals(72, estimator.getEstimatedPose().x(), 1e-9);
        assertEquals(72, estimator.getEstimatedPose().y(), 1e-9);
        assertEquals(0.5, estimator.getEstimatedPose().heading(), 1e-9);
    }

    @Test
    void explicitInitialPoseSurvivesFirstOdometry() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(
                PoseEstimatorConfig.defaults(), new Pose(10, 20, 0));
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        assertEquals(10, estimator.getEstimatedPose().x(), 1e-9);
        // Then moves by odometry deltas from there.
        estimator.updateOdometry(new Pose(74, 72, 0), 100 * MS);
        assertEquals(12, estimator.getEstimatedPose().x(), 1e-9);
    }

    @Test
    void odometryDeltaMovesEstimateInRobotFrame() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(
                PoseEstimatorConfig.defaults(), new Pose(0, 0, Math.PI / 2));
        estimator.updateOdometry(new Pose(0, 0, 0), 0);
        estimator.updateOdometry(new Pose(10, 0, 0), 100 * MS);
        // Facing +y, driving "forward" 10 in odometry moves estimate +y.
        assertEquals(0, estimator.getEstimatedPose().x(), 1e-9);
        assertEquals(10, estimator.getEstimatedPose().y(), 1e-9);
    }

    @Test
    void visionFixPullsEstimateTowardFix() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        VisionResult result = estimator.addVisionMeasurement(
                new Pose(74, 72, 0), 0);
        assertEquals(VisionResult.ACCEPTED, result);
        double x = estimator.getEstimatedPose().x();
        assertTrue(x > 72 && x < 74, "estimate should move partway, was " + x);
    }

    @Test
    void outlierFixIsRejectedByGate() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        VisionResult result = estimator.addVisionMeasurement(
                new Pose(20, 120, 2.0), 0);
        assertEquals(VisionResult.REJECTED_OUTLIER, result);
        assertEquals(72, estimator.getEstimatedPose().x(), 1e-9);
        assertEquals(1, estimator.getStats().rejectedOutlier());
        assertTrue(estimator.getStats().lastGateDistance() > 3.0);
    }

    @Test
    void gateCanBeDisabledButClampStillApplies() {
        PoseEstimatorConfig config = PoseEstimatorConfig.builder()
                .gateThreshold(Double.POSITIVE_INFINITY)
                .visionStdDevs(PoseStdDevs.inchesAndDegrees(0.01, 0.1))
                .initialStdDevs(PoseStdDevs.inchesAndDegrees(10, 30))
                .maxCorrectionInches(2.0)
                .build();
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(config);
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        assertEquals(VisionResult.ACCEPTED,
                estimator.addVisionMeasurement(new Pose(120, 72, 0), 0));
        assertEquals(74, estimator.getEstimatedPose().x(), 1e-9);
    }

    @Test
    void correctionClampBoundsHeadingToo() {
        PoseEstimatorConfig config = PoseEstimatorConfig.builder()
                .gateThreshold(Double.POSITIVE_INFINITY)
                .visionStdDevs(PoseStdDevs.inchesAndDegrees(0.01, 0.1))
                .initialStdDevs(PoseStdDevs.inchesAndDegrees(10, 90))
                .maxCorrectionHeadingDegrees(5.0)
                .build();
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(config);
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        estimator.addVisionMeasurement(new Pose(72, 72, Math.PI), 0);
        // Innovation of pi wraps to -pi, so the clamped correction is
        // -5 degrees, reported normalized as 355 degrees.
        assertEquals(Math.toRadians(355),
                estimator.getEstimatedPose().heading(), 1e-9);
    }

    @Test
    void delayedFixIsAppliedAtCaptureTimeThenReplayed() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        // Drive +x at 20 in/s for 0.5 s; odometry is exact here.
        for (int i = 0; i <= 10; i++) {
            estimator.updateOdometry(new Pose(72 + i, 72, 0), i * 50 * MS);
        }
        // A picture taken at t=0 (robot truly at x=74 then, odometry
        // said 72) arrives at t=0.5 s. Correcting at capture time and
        // replaying must shift the *current* pose by the same amount,
        // not drag it back toward x=74.
        double before = estimator.getEstimatedPose().x();
        assertEquals(VisionResult.ACCEPTED,
                estimator.addVisionMeasurement(new Pose(74, 72, 0), 0));
        double after = estimator.getEstimatedPose().x();
        assertTrue(after > before, "current pose should shift forward");
        assertTrue(after > 82, "must not be dragged back to capture pose, was " + after);
    }

    @Test
    void staleFixIsRejected() {
        PoseEstimatorConfig config = PoseEstimatorConfig.builder()
                .historyDurationSeconds(0.5)
                .build();
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(config);
        for (int i = 0; i <= 20; i++) {
            estimator.updateOdometry(new Pose(72 + i * 0.1, 72, 0), i * 100 * MS);
        }
        assertEquals(VisionResult.REJECTED_STALE,
                estimator.addVisionMeasurement(new Pose(72, 72, 0), 0));
    }

    @Test
    void futureFixIsRejectedButSmallSkewIsClamped() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(72, 72, 0), 1_000 * MS);
        assertEquals(VisionResult.REJECTED_FUTURE,
                estimator.addVisionMeasurement(new Pose(72, 72, 0), 5_000 * MS));
        assertEquals(VisionResult.ACCEPTED,
                estimator.addVisionMeasurement(new Pose(72.5, 72, 0), 1_050 * MS));
    }

    @Test
    void disabledIsPureOdometryPassthrough() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        estimator.addVisionMeasurement(new Pose(74, 72, 0), 0);
        assertTrue(estimator.getEstimatedPose().x() > 72);
        estimator.setEnabled(false);
        assertFalse(estimator.isEnabled());
        assertEquals(72, estimator.getEstimatedPose().x(), 1e-9);
        estimator.updateOdometry(new Pose(80, 70, 0.3), 100 * MS);
        assertEquals(80, estimator.getEstimatedPose().x(), 1e-9);
        assertEquals(70, estimator.getEstimatedPose().y(), 1e-9);
        assertEquals(VisionResult.REJECTED_DISABLED,
                estimator.addVisionMeasurement(new Pose(0, 0, 0), 100 * MS));
        // Re-enabling resumes fusion from the odometry pose.
        estimator.setEnabled(true);
        assertEquals(VisionResult.ACCEPTED,
                estimator.addVisionMeasurement(new Pose(81, 70, 0.3), 100 * MS));
        assertTrue(estimator.getEstimatedPose().x() > 80);
    }

    @Test
    void configCanStartDisabled() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(
                PoseEstimatorConfig.builder().enabled(false).build());
        estimator.updateOdometry(new Pose(50, 50, 0), 0);
        assertEquals(50, estimator.getEstimatedPose().x(), 1e-9);
        assertEquals(VisionResult.REJECTED_DISABLED,
                estimator.addVisionMeasurement(new Pose(51, 50, 0), 0));
    }

    @Test
    void hardResetSnapsAndOdometryContinuesFromThere() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        estimator.updateOdometry(new Pose(82, 72, 0), 100 * MS);
        estimator.resetPose(new Pose(20, 20, Math.PI));
        assertEquals(20, estimator.getEstimatedPose().x(), 1e-9);
        estimator.updateOdometry(new Pose(83, 72, 0), 200 * MS);
        // Facing -x after reset: +1 odometry x moves estimate -x.
        assertEquals(19, estimator.getEstimatedPose().x(), 1e-9);
    }

    @Test
    void resetToVisionBypassesGate() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        estimator.resetToVision(VisionMeasurement.of(new Pose(10, 130, 1.0), 0));
        assertEquals(10, estimator.getEstimatedPose().x(), 1e-9);
        assertEquals(130, estimator.getEstimatedPose().y(), 1e-9);
    }

    @Test
    void headingInnovationWrapsAcrossZero() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(72, 72, Math.toRadians(359)), 0);
        VisionResult result = estimator.addVisionMeasurement(
                new Pose(72, 72, Math.toRadians(1)), 0);
        assertEquals(VisionResult.ACCEPTED, result);
        double headingDeg = Math.toDegrees(estimator.getEstimatedPose().heading());
        assertTrue(headingDeg > 359 || headingDeg < 1,
                "estimate should nudge across 0, was " + headingDeg);
        assertEquals(Math.toRadians(2),
                estimator.getStats().lastInnovationHeadingRadians(), 1e-9);
    }

    @Test
    void nanAxisIsLeftAlone() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(72, 72, 0.4), 0);
        VisionResult result = estimator.addVisionMeasurement(
                new Pose(74, 72, Double.NaN), 0);
        assertEquals(VisionResult.ACCEPTED, result);
        assertEquals(0.4, estimator.getEstimatedPose().heading(), 1e-9);
        assertTrue(estimator.getEstimatedPose().x() > 72);
    }

    @Test
    void allNanFixIsInvalid() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator();
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        assertEquals(VisionResult.REJECTED_INVALID, estimator.addVisionMeasurement(
                new Pose(Double.NaN, Double.NaN, Double.NaN), 0));
        assertEquals(1, estimator.getStats().rejectedInvalid());
    }

    @Test
    void visionBeforeAnyOdometrySeedsEstimate() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        assertEquals(VisionResult.ACCEPTED,
                estimator.addVisionMeasurement(new Pose(30, 40, 0), 0));
        assertEquals(30, estimator.getEstimatedPose().x(), 1e-9);
        estimator.updateOdometry(new Pose(72, 72, 0), 100 * MS);
        assertEquals(30, estimator.getEstimatedPose().x(), 1e-9);
    }

    @Test
    void resetBeforeAnyOdometrySurvivesFirstUpdate() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator();
        estimator.resetPose(new Pose(15, 15, 0));
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        assertEquals(15, estimator.getEstimatedPose().x(), 1e-9);
    }

    @Test
    void uncertaintyGrowsWithTravelAndShrinksOnFix() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(0, 0, 0), 0);
        double startStd = estimator.getStdDevs().xInches();
        for (int i = 1; i <= 50; i++) {
            estimator.updateOdometry(new Pose(i * 2.0, 0, 0), i * 50 * MS);
        }
        double grownStd = estimator.getStdDevs().xInches();
        assertTrue(grownStd > startStd, "travel should grow uncertainty");
        estimator.addVisionMeasurement(
                estimator.getEstimatedPose(), 50 * 50 * MS);
        assertTrue(estimator.getStdDevs().xInches() < grownStd,
                "an accepted fix should shrink uncertainty");
    }

    @Test
    void velocityTracksOdometryMotion() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator();
        estimator.updateOdometry(new Pose(0, 0, 0), 0);
        estimator.updateOdometry(new Pose(2, 0, 0.1), 100 * MS);
        assertEquals(20, estimator.getVelocity().vxInchesPerSecond(), 1e-9);
        assertEquals(1.0, estimator.getVelocity().omegaRadiansPerSecond(), 1e-9);
    }

    @Test
    void repeatedFixesConvergeToStationaryTruth() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(70, 72, 0), 0);
        for (int i = 1; i <= 30; i++) {
            estimator.updateOdometry(new Pose(70, 72, 0), i * 50 * MS);
            estimator.addVisionMeasurement(new Pose(72, 72, 0), i * 50 * MS);
        }
        assertEquals(72, estimator.getEstimatedPose().x(), 0.05);
    }

    @Test
    void perFixStdDevsOverrideConfig() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        // A fix claiming huge uncertainty barely moves the estimate.
        estimator.addVisionMeasurement(new Pose(76, 72, 0), 0,
                PoseStdDevs.inchesAndDegrees(100, 90));
        assertTrue(estimator.getEstimatedPose().x() < 72.1);
    }

    @Test
    void statsCountEveryOutcome() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator(trustingVision());
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        estimator.addVisionMeasurement(new Pose(72.5, 72, 0), 0);
        estimator.addVisionMeasurement(new Pose(0, 0, 0), 0);
        estimator.addVisionMeasurement(
                new Pose(Double.NaN, Double.NaN, Double.NaN), 0);
        PoseEstimatorStats stats = estimator.getStats();
        assertEquals(1, stats.accepted());
        assertEquals(1, stats.rejectedOutlier());
        assertEquals(1, stats.rejectedInvalid());
        assertEquals(2, stats.totalRejected());
    }

    @Test
    void invalidConfigAndStdDevsThrow() {
        assertThrows(IllegalArgumentException.class,
                () -> new PoseStdDevs(-1, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> PoseEstimatorConfig.builder().gateThreshold(0));
        assertThrows(IllegalArgumentException.class,
                () -> PoseEstimatorConfig.builder().maxCorrectionInches(-1));
        assertThrows(IllegalArgumentException.class,
                () -> PoseEstimatorConfig.builder().maxHistoryEntries(1));
    }

    @Test
    void estimatedPoseIsACopy() {
        KalmanPoseEstimator estimator = new KalmanPoseEstimator();
        estimator.updateOdometry(new Pose(72, 72, 0), 0);
        Pose pose = estimator.getEstimatedPose();
        pose.setX(0);
        assertEquals(72, estimator.getEstimatedPose().x(), 1e-9);
    }
}
