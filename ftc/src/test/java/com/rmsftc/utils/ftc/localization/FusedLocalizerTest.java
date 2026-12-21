package com.rmsftc.utils.ftc.localization;

import com.pedropathing.localization.Localizer;
import com.pedropathing.localization.MotionState;
import com.pedropathing.math.Pose;
import com.pedropathing.math.Velocity;
import com.rmsftc.utils.estimation.PoseEstimatorConfig;
import com.rmsftc.utils.estimation.PoseStdDevs;
import com.rmsftc.utils.estimation.VisionResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FusedLocalizerTest {

    /** A stand-in Pinpoint localizer the test drives by hand. */
    private static final class FakeLocalizer implements Localizer {
        Pose pose = new Pose(72, 72, 0);
        int updates;

        @Override
        public void setPose(Pose pose) {
            this.pose = pose;
        }

        @Override
        public MotionState state() {
            return MotionState.ofVelocity(pose, new Velocity(1, 2, 0.3));
        }

        @Override
        public void update() {
            updates++;
        }

        @Override
        public void reset() {
            pose = Pose.zero();
        }
    }

    private static FusedLocalizer fused(FakeLocalizer fake) {
        return new FusedLocalizer(fake, PoseEstimatorConfig.builder()
                .visionStdDevs(PoseStdDevs.inchesAndDegrees(0.5, 1.0))
                .initialStdDevs(PoseStdDevs.inchesAndDegrees(1.0, 5.0))
                .build());
    }

    @Test
    void updateFeedsOdometryAndStateReportsFusedPose() {
        FakeLocalizer fake = new FakeLocalizer();
        FusedLocalizer localizer = fused(fake);
        localizer.update();
        assertEquals(1, fake.updates);
        assertEquals(72, localizer.pose().x(), 1e-9);
        // Velocity passes through from the wrapped localizer.
        assertEquals(1, localizer.velocity().vx, 1e-9);
        assertEquals(0.3, localizer.velocity().omega, 1e-9);
    }

    @Test
    void visionFixMovesFusedPoseButNotOdometry() {
        FakeLocalizer fake = new FakeLocalizer();
        FusedLocalizer localizer = fused(fake);
        localizer.update();
        long now = System.nanoTime();
        // Capture time must be on the estimator's clock; use a fix
        // stamped just now (within the future-skew tolerance).
        VisionResult result = localizer.addVisionMeasurement(
                new Pose(74, 72, 0), now);
        assertEquals(VisionResult.ACCEPTED, result);
        assertTrue(localizer.pose().x() > 72);
        assertEquals(72, localizer.getOdometryPose().x(), 1e-9);
    }

    @Test
    void fusionDisabledIsPassthrough() {
        FakeLocalizer fake = new FakeLocalizer();
        FusedLocalizer localizer = fused(fake);
        localizer.update();
        localizer.setFusionEnabled(false);
        fake.pose = new Pose(80, 70, 0.2);
        localizer.update();
        assertEquals(80, localizer.pose().x(), 1e-9);
        assertEquals(70, localizer.pose().y(), 1e-9);
        assertEquals(VisionResult.REJECTED_DISABLED,
                localizer.addVisionMeasurement(new Pose(0, 0, 0), System.nanoTime()));
    }

    @Test
    void setPoseHardResetsBoth() {
        FakeLocalizer fake = new FakeLocalizer();
        FusedLocalizer localizer = fused(fake);
        localizer.update();
        localizer.setPose(new Pose(20, 20, 1.0));
        assertEquals(20, fake.pose.x(), 1e-9);
        assertEquals(20, localizer.pose().x(), 1e-9);
        fake.pose = new Pose(21, 20, 1.0);
        localizer.update();
        assertTrue(localizer.pose().x() > 20.9);
    }

    @Test
    void resetReseedsFromWrappedLocalizer() {
        FakeLocalizer fake = new FakeLocalizer();
        FusedLocalizer localizer = fused(fake);
        localizer.update();
        localizer.reset();
        assertEquals(0, localizer.pose().x(), 1e-9);
    }

    @Test
    void debugCarriesFusionInfo() {
        FakeLocalizer fake = new FakeLocalizer();
        FusedLocalizer localizer = fused(fake);
        localizer.update();
        assertTrue(localizer.debug().containsKey("fusedPose"));
        assertEquals(Boolean.TRUE, localizer.debug().get("fusionEnabled"));
    }
}
