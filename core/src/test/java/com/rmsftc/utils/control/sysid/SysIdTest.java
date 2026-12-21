package com.rmsftc.utils.control.sysid;

import com.rmsftc.utils.control.PositionController;
import com.rmsftc.utils.control.VelocityController;
import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SysIdTest {

    private static final double KS = 0.05;
    private static final double KV = 1.0 / 2800;
    private static final double KA = 0.0002;

    private static SysIdConfig unboundedConfig() {
        return SysIdConfig.builder()
                .allowUnboundedPosition()
                .maxPower(0.6)
                .quasistaticRampRate(0.05)
                .dynamicStepPower(0.5)
                .dynamicTimeoutSeconds(3.0)
                .cooldownSeconds(0.1)
                .build();
    }

    private static SysIdRunner runFullSuite(SimulatedMotor plant, SysIdConfig config) {
        SysIdRunner runner = new SysIdRunner(plant, config);
        runner.startAll();
        assertEquals(SysIdState.FINISHED, runner.runToCompletion(0.02));
        return runner;
    }

    @Test
    void regressionRecoversExactCoefficients() {
        double[][] x = new double[50][3];
        double[] y = new double[50];
        for (int i = 0; i < 50; i++) {
            double v = -1000 + i * 40.0;
            double a = (i % 7 - 3) * 500.0;
            x[i] = new double[]{Math.signum(v), v, a};
            y[i] = KS * Math.signum(v) + KV * v + KA * a;
        }
        Regression fit = Regression.fit(y, x);
        assertEquals(KS, fit.coefficient(0), 1e-9);
        assertEquals(KV, fit.coefficient(1), 1e-12);
        assertEquals(KA, fit.coefficient(2), 1e-12);
        assertEquals(1.0, fit.getRSquared(), 1e-12);
        assertEquals(0.0, fit.getRmse(), 1e-12);
    }

    @Test
    void regressionRejectsDependentTerms() {
        double[][] x = {{1, 0}, {1, 0}, {1, 0}, {1, 0}};
        double[] y = {1, 2, 3, 4};
        assertThrows(IllegalArgumentException.class, () -> Regression.fit(y, x));
        assertThrows(IllegalArgumentException.class,
                () -> Regression.fit(new double[]{1}, new double[][]{{1, 2}}));
    }

    @Test
    void fullSuiteRecoversKnownGains() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA);
        SysIdRunner runner = runFullSuite(plant, unboundedConfig());
        SysIdResult result = runner.analyze();
        System.out.println("SysId recovery: " + result.summary());
        assertEquals(KS, result.getKS(), 0.01);
        assertEquals(KV, result.getKV(), KV * 0.05);
        assertEquals(KA, result.getKA(), KA * 0.25);
        assertTrue(result.getRSquared() > 0.98, result.summary());
        assertFalse(result.hasWarning(SysIdWarning.SINGLE_DIRECTION));
        assertFalse(result.hasWarning(SysIdWarning.NO_DYNAMIC_DATA));
        // Power cut at the end.
        assertEquals(0.0, plant.getCommandedPower(), 0.0);
    }

    @Test
    void noisyPlantStillRecoversGains() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA)
                .withVelocityNoise(8.0, 42L)
                .withPositionQuantization(1.0);
        SysIdRunner runner = runFullSuite(plant, unboundedConfig());
        SysIdResult result = runner.analyze();
        System.out.println("SysId noisy recovery: " + result.summary());
        assertEquals(KS, result.getKS(), 0.02);
        assertEquals(KV, result.getKV(), KV * 0.08);
        assertEquals(KA, result.getKA(), KA * 0.4);
        assertTrue(result.getRSquared() > 0.9, result.summary());
    }

    @Test
    void elevatorGravityTermRecovered() {
        double kG = 0.12;
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA, kG,
                PositionUnit.RAW, VelocityUnit.RAW_PER_SECOND);
        SysIdRunner runner = runFullSuite(plant, unboundedConfig());
        SysIdResult result = runner.analyze(
                SysIdAnalyzer.options().gravityConstant().build());
        System.out.println("SysId gravity recovery: " + result.summary());
        assertEquals(kG, result.getKG(), 0.02);
        assertEquals(KS, result.getKS(), 0.015);
        PositionController position = result.toPositionController();
        assertEquals(kG, position.kG.get(), 0.02);
    }

    @Test
    void quasistaticOnlyWarnsAndZeroesKA() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA);
        SysIdRunner runner = new SysIdRunner(plant, unboundedConfig());
        runner.startQuasistatic();
        runner.runToCompletion(0.02);
        SysIdResult result = runner.analyze();
        assertTrue(result.hasWarning(SysIdWarning.NO_DYNAMIC_DATA));
        assertEquals(0.0, result.getKA(), 0.0);
        assertEquals(KV, result.getKV(), KV * 0.1);
    }

    @Test
    void resultAppliesToControllersAndGeneratesCode() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA);
        SysIdResult result = runFullSuite(plant, unboundedConfig()).analyze();
        VelocityController velocity = result.toVelocityController();
        assertEquals(result.getKS(), velocity.kS.get(), 0.0);
        assertEquals(result.getKV(), velocity.kV.get(), 0.0);
        assertEquals(result.getKA(), velocity.kA.get(), 0.0);
        assertTrue(result.toJavaCode().contains("VelocityController"));
        assertTrue(result.toKotlinCode().contains("val kS"));
        assertEquals(result.getKS() * 12, result.kSVolts(), 1e-12);
        // kV per RPM vs per raw unit/sec: raw factor 1, RPM factor 60.
        assertEquals(result.getKV() / 60, result.kVIn(VelocityUnit.RPM), 1e-15);
    }

    @Test
    void csvRoundTrips() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA);
        SysIdData data = runFullSuite(plant, unboundedConfig()).getData();
        SysIdData reloaded = SysIdData.fromCsv(data.toCsv(),
                PositionUnit.RAW, VelocityUnit.RAW_PER_SECOND);
        assertEquals(data.size(), reloaded.size());
        SysIdResult result = SysIdAnalyzer.analyze(reloaded);
        assertEquals(KV, result.getKV(), KV * 0.05);
        assertThrows(IllegalArgumentException.class, () ->
                SysIdData.fromCsv("bogus,line\n", PositionUnit.RAW,
                        VelocityUnit.RAW_PER_SECOND));
    }

    // ---- safety ----

    @Test
    void boundsRequiredUnlessExplicitlyUnbounded() {
        SysIdRunner runner = new SysIdRunner(new SimulatedMotor(KS, KV, KA),
                SysIdConfig.builder().build());
        assertThrows(IllegalStateException.class, runner::startAll);
    }

    @Test
    void positionBoundAbortsAndCutsPower() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA);
        SysIdRunner runner = new SysIdRunner(plant, SysIdConfig.builder()
                .positionBounds(-500, 500)
                .maxPower(0.6)
                .quasistaticRampRate(0.2)
                .build());
        runner.start(SysIdTestType.QUASISTATIC, SysIdDirection.FORWARD);
        assertEquals(SysIdState.ABORTED, runner.runToCompletion(0.02));
        assertEquals(SysIdAbortReason.POSITION_BOUND, runner.getAbortReason());
        assertEquals(0.0, plant.getCommandedPower(), 0.0);
        assertTrue(Math.abs(plant.getTruePosition()) < 700,
                "position=" + plant.getTruePosition());
    }

    @Test
    void startingOutsideBoundsRefused() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA);
        plant.setState(5000, 0);
        SysIdRunner runner = new SysIdRunner(plant, SysIdConfig.builder()
                .positionBounds(0, 3000).build());
        assertThrows(IllegalStateException.class, runner::startAll);
    }

    @Test
    void powerAndVoltageCapsRespected() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA);
        SysIdRunner runner = new SysIdRunner(plant, SysIdConfig.builder()
                .allowUnboundedPosition()
                .maxPower(0.9)
                .maxVoltage(3.0)
                .batteryVoltage(() -> 12.0)
                .dynamicStepPower(0.8)
                .dynamicTimeoutSeconds(0.5)
                .build());
        runner.start(SysIdTestType.DYNAMIC, SysIdDirection.FORWARD);
        runner.runToCompletion(0.02);
        for (SysIdSample sample : runner.getData().getSamples()) {
            assertTrue(Math.abs(sample.power) <= 0.25 + 1e-12);
            assertTrue(Math.abs(sample.voltage) <= 3.0 + 1e-9);
        }
    }

    @Test
    void velocityCapAborts() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA);
        SysIdRunner runner = new SysIdRunner(plant, SysIdConfig.builder()
                .allowUnboundedPosition()
                .maxVelocity(300)
                .dynamicStepPower(0.6)
                .build());
        runner.start(SysIdTestType.DYNAMIC, SysIdDirection.FORWARD);
        assertEquals(SysIdState.ABORTED, runner.runToCompletion(0.02));
        assertEquals(SysIdAbortReason.VELOCITY_LIMIT, runner.getAbortReason());
    }

    @Test
    void hardStopStallAborts() {
        // Plant that moves, then hits a wall at position 400.
        SysIdMechanism wall = new SysIdMechanism() {
            private final SimulatedMotor inner = new SimulatedMotor(KS, KV, KA);
            @Override public void setPower(double power) { inner.setPower(power); }
            @Override public void update(double dt) {
                inner.update(dt);
                if (inner.getTruePosition() > 400) inner.setState(400, 0);
            }
            @Override public void stopNow() { inner.stopNow(); }
            @Override public double getPosition() { return inner.getPosition(); }
            @Override public double getVelocity() { return inner.getVelocity(); }
        };
        SysIdRunner runner = new SysIdRunner(wall, SysIdConfig.builder()
                .positionBounds(-10000, 10000)
                .dynamicStepPower(0.6)
                .dynamicTimeoutSeconds(10)
                .stallDetection(0.25, 5.0, 0.3)
                .build());
        runner.start(SysIdTestType.DYNAMIC, SysIdDirection.FORWARD);
        assertEquals(SysIdState.ABORTED, runner.runToCompletion(0.02));
        assertEquals(SysIdAbortReason.STALL, runner.getAbortReason());
    }

    @Test
    void loopStallWatchdogAborts() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA);
        SysIdRunner runner = new SysIdRunner(plant, unboundedConfig());
        runner.start(SysIdTestType.DYNAMIC, SysIdDirection.FORWARD);
        runner.update(0.02);
        runner.update(1.0); // loop froze for a second with power applied
        assertEquals(SysIdState.ABORTED, runner.getState());
        assertEquals(SysIdAbortReason.LOOP_STALLED, runner.getAbortReason());
        assertEquals(0.0, plant.getCommandedPower(), 0.0);
    }

    @Test
    void userAbortAndListenerCallbacks() {
        SimulatedMotor plant = new SimulatedMotor(KS, KV, KA);
        SysIdRunner runner = new SysIdRunner(plant, unboundedConfig());
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger aborts = new AtomicInteger();
        List<SysIdSample> heard = new ArrayList<>();
        runner.setListener(new SysIdListener() {
            @Override public void onTestStart(SysIdTestType t, SysIdDirection d) {
                starts.incrementAndGet();
            }
            @Override public void onSample(SysIdSample sample) { heard.add(sample); }
            @Override public void onAbort(SysIdAbortReason reason, String detail) {
                aborts.incrementAndGet();
            }
        });
        runner.startAll();
        for (int i = 0; i < 10; i++) runner.update(0.02);
        runner.abort();
        assertEquals(SysIdState.ABORTED, runner.getState());
        assertEquals(SysIdAbortReason.USER, runner.getAbortReason());
        assertEquals(1, starts.get());
        assertEquals(1, aborts.get());
        assertEquals(10, heard.size());
        assertEquals(0.0, plant.getCommandedPower(), 0.0);
    }

    @Test
    void sensorNaNAborts() {
        SysIdMechanism broken = new SysIdMechanism() {
            @Override public void setPower(double power) {}
            @Override public double getPosition() { return Double.NaN; }
            @Override public double getVelocity() { return 0; }
        };
        SysIdRunner runner = new SysIdRunner(broken, unboundedConfig());
        runner.start(SysIdTestType.DYNAMIC, SysIdDirection.FORWARD);
        runner.update(0.02);
        assertEquals(SysIdState.ABORTED, runner.getState());
        assertEquals(SysIdAbortReason.SENSOR_INVALID, runner.getAbortReason());
    }

    @Test
    void configValidation() {
        assertThrows(IllegalArgumentException.class,
                () -> SysIdConfig.builder().maxPower(2));
        assertThrows(IllegalArgumentException.class,
                () -> SysIdConfig.builder().positionBounds(10, 10));
        assertThrows(IllegalArgumentException.class,
                () -> SysIdConfig.builder().quasistaticRampRate(0));
        SysIdConfig config = SysIdConfig.builder()
                .positionBounds(PositionUnit.DEGREE.of(0),
                        PositionUnit.DEGREE.of(180), PositionUnit.ticks(560))
                .build();
        assertEquals(280, config.getPositionMax(), 1e-9);
    }

    @Test
    void analyzeRejectsEmptyData() {
        assertThrows(IllegalArgumentException.class,
                () -> SysIdAnalyzer.analyze(new SysIdData(new ArrayList<>())));
    }
}
