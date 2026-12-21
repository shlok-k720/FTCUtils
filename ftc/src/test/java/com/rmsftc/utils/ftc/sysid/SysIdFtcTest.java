package com.rmsftc.utils.ftc.sysid;

import com.rmsftc.utils.control.PositionController;
import com.rmsftc.utils.control.VelocityController;
import com.rmsftc.utils.control.profile.ProfileConstraints;
import com.rmsftc.utils.control.profile.ProfileType;
import com.rmsftc.utils.control.sysid.SimulatedMotor;
import com.rmsftc.utils.control.sysid.SysIdConfig;
import com.rmsftc.utils.control.sysid.SysIdResult;
import com.rmsftc.utils.control.sysid.SysIdRunner;
import com.rmsftc.utils.control.sysid.SysIdState;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;
import com.rmsftc.utils.ftc.dashboard.pages.SysIdPage;
import com.rmsftc.utils.ftc.hardware.Actuator;
import com.rmsftc.utils.ftc.hardware.Direction;
import com.rmsftc.utils.ftc.hardware.ProfiledActuatorController;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Actuator adapters + dashboard page, over a simulated plant. */
class SysIdFtcTest {

    /** An Actuator whose physics is a SimulatedMotor. */
    static final class FakeActuator implements Actuator {
        final SimulatedMotor plant = new SimulatedMotor(0.05, 1.0 / 2800, 0.0002);
        private final PositionController positionController = new PositionController();
        private final VelocityController velocityController = new VelocityController();
        private double targetPower;
        private double targetVelocity;
        private double targetPosition;
        private double minLimit = Double.NEGATIVE_INFINITY;
        private double maxLimit = Double.POSITIVE_INFINITY;
        private Direction direction = Direction.FORWARD;
        private String mode = "POWER";

        FakeActuator() {
            positionController.claimOwnership(this);
            velocityController.claimOwnership(this);
        }

        @Override public void setPower(double power) {
            targetPower = power; mode = "POWER";
        }
        @Override public double getPower() { return plant.getCommandedPower(); }
        @Override public double getTargetPower() { return targetPower; }
        @Override public double getAppliedPower() { return plant.getCommandedPower(); }
        @Override public void setVelocity(double velocity) {
            targetVelocity = velocity; mode = "VELOCITY";
        }
        @Override public double getVelocity() { return plant.getVelocity(); }
        @Override public double getTargetVelocity() { return targetVelocity; }
        @Override public VelocityUnit getVelocityUnit() {
            return VelocityUnit.ticksPerSecond(560);
        }
        @Override public void setPosition(double position) {
            targetPosition = Math.max(minLimit, Math.min(maxLimit, position));
            mode = "POSITION";
        }
        @Override public double getPosition() { return plant.getPosition(); }
        @Override public double getTargetPosition() { return targetPosition; }
        @Override public PositionUnit getPositionUnit() {
            return PositionUnit.ticks(560);
        }
        @Override public PositionController getPositionController() {
            return positionController;
        }
        @Override public VelocityController getVelocityController() {
            return velocityController;
        }
        @Override public void setDirection(Direction direction) {
            this.direction = direction;
        }
        @Override public Direction getDirection() { return direction; }
        @Override public void setPositionLimits(double min, double max) {
            minLimit = min; maxLimit = max;
        }
        @Override public double getPositionLimitMin() { return minLimit; }
        @Override public double getPositionLimitMax() { return maxLimit; }
        @Override public boolean update(double dtSeconds) {
            plant.setPower(targetPower);
            plant.update(dtSeconds);
            return true;
        }
        @Override public void stop() { targetPower = 0; }
        @Override public void stopNow() { targetPower = 0; plant.stopNow(); }
        @Override public void reset() { targetPower = 0; }
        @Override public String getModeName() { return mode; }
    }

    private static SysIdConfig fastConfig() {
        return SysIdConfig.builder()
                .allowUnboundedPosition()
                .maxPower(0.6)
                .quasistaticRampRate(0.05)
                .dynamicTimeoutSeconds(3.0)
                .cooldownSeconds(0.1)
                .build();
    }

    @Test
    void actuatorRunnerRecoversGains() {
        FakeActuator actuator = new FakeActuator();
        SysIdRunner runner = ActuatorSysIdMechanism.runner(actuator, fastConfig());
        runner.startAll();
        assertEquals(SysIdState.FINISHED, runner.runToCompletion(0.02));
        SysIdResult result = runner.analyze();
        assertEquals(0.05, result.getKS(), 0.01);
        assertEquals(1.0 / 2800, result.getKV(), 1.0 / 2800 * 0.05);
        assertEquals("tick/s", result.getVelocityUnit().getName());
    }

    @Test
    void boundsFilledFromActuatorLimits() {
        FakeActuator actuator = new FakeActuator();
        actuator.setPositionLimits(-100, 3000);
        SysIdRunner runner = ActuatorSysIdMechanism.runner(actuator,
                SysIdConfig.builder().build());
        assertTrue(runner.getConfig().hasPositionBounds());
        assertEquals(-100, runner.getConfig().getPositionMin(), 0.0);
        assertEquals(3000, runner.getConfig().getPositionMax(), 0.0);
    }

    @Test
    void profiledActuatorControllerReachesGoal() {
        FakeActuator actuator = new FakeActuator();
        actuator.setPositionLimits(0, 4000);
        actuator.getPositionController().p.set(0.0015);
        ProfiledActuatorController lift = new ProfiledActuatorController(
                actuator, ProfileConstraints.of(1500, 6000, 40000), ProfileType.S_CURVE,
                c -> {
                    c.kS.set(0.05);
                    c.kV.set(1.0 / 2800);
                    c.kA.set(0.0002);
                });
        lift.setGoal(99999); // clamped to the 4000 limit
        assertEquals(4000, lift.getGoalPosition(), 0.0);
        lift.setGoal(3000);
        for (int i = 0; i < 500; i++) lift.update(0.02);
        assertTrue(lift.atGoal(15), "position=" + actuator.getPosition());
    }

    @Test
    void dashboardPageRunsFitsAndAborts() {
        FakeActuator actuator = new FakeActuator();
        SysIdRunner runner = ActuatorSysIdMechanism.runner(actuator, fastConfig());
        SysIdPage page = new SysIdPage("lift", runner);
        assertEquals("sysid", page.id());
        assertTrue(page.html().contains("sysid-abort"));
        assertTrue(page.html().contains("Copy"));

        Response data = page.onApi(request("GET", "/data", null));
        assertEquals(200, data.status());
        assertTrue(data.body().contains("\"state\":\"IDLE\""));

        Response started = page.onApi(request("POST", "/start",
                params("type", "ALL", "direction", "BOTH", "mechanism", "lift")));
        assertEquals(200, started.status());
        assertTrue(runner.isRunning());
        // The page starts; the loop ticks.
        assertEquals(SysIdState.FINISHED, runner.runToCompletion(0.02));

        Response fit = page.onApi(request("POST", "/fit",
                params("mechanism", "lift")));
        assertEquals(200, fit.status());
        assertTrue(fit.body().contains("\"rSquared\""), fit.body());
        assertTrue(fit.body().contains("VelocityController"), fit.body());
        assertTrue(fit.body().contains("val kS"), fit.body());

        Response csv = page.onApi(request("GET", "/csv",
                params("mechanism", "lift")));
        assertTrue(csv.body().startsWith("test,direction,"));

        // Abort path.
        page.onApi(request("POST", "/start",
                params("type", "DYNAMIC", "direction", "FORWARD")));
        runner.update(0.02);
        Response aborted = page.onApi(request("POST", "/abort", null));
        assertEquals(200, aborted.status());
        assertEquals(SysIdState.ABORTED, runner.getState());

        // Unknown mechanism / route.
        assertEquals(400, page.onApi(request("GET", "/data",
                params("mechanism", "nope"))).status());
        assertEquals(404, page.onApi(request("GET", "/bogus", null)).status());
    }

    @Test
    void dashboardPageMultipleMechanisms() {
        Map<String, SysIdRunner> runners = new HashMap<>();
        runners.put("lift", ActuatorSysIdMechanism.runner(
                new FakeActuator(), fastConfig()));
        runners.put("shooter", ActuatorSysIdMechanism.runner(
                new FakeActuator(), fastConfig()));
        SysIdPage page = new SysIdPage(runners);
        Response data = page.onApi(request("GET", "/data",
                params("mechanism", "shooter")));
        assertTrue(data.body().contains("\"mechanism\":\"shooter\""));
        assertTrue(data.body().contains("lift"));
    }

    private static Request request(String method, String path,
                                   Map<String, String> query) {
        return new Request(method, path,
                query == null ? Collections.<String, String>emptyMap() : query,
                Collections.<String, String>emptyMap(), "");
    }

    private static Map<String, String> params(String... keysAndValues) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }
}
