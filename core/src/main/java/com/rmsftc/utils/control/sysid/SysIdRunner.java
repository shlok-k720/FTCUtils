package com.rmsftc.utils.control.sysid;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * Runs SysId tests on a mechanism: quasistatic power ramps and
 * dynamic power steps, forward and reverse, logging every sample —
 * with the safety limits from {@link SysIdConfig} enforced on every
 * tick. Non-blocking: start a sequence, then call
 * {@link #update(double)} once per OpMode loop until
 * {@link #isRunning()} is false.
 *
 * <pre>
 * SysIdRunner runner = new SysIdRunner(
 *         new ActuatorSysIdMechanism(liftMotor),
 *         SysIdConfig.builder().positionBounds(0, 3000).maxPower(0.6).build());
 * runner.startAll();              // quasistatic fwd/rev, dynamic fwd/rev
 * // in the loop:
 * runner.update(dtSeconds);
 * if (runner.getState() == SysIdState.FINISHED) {
 *     SysIdResult result = runner.analyze();
 *     result.applyTo(liftMotor.getVelocityController());
 * }
 * </pre>
 *
 * <p>Kotlin:
 * <pre>
 * val runner = SysIdRunner(mechanism, sysIdConfig {
 *     positionBounds(0.0, 3000.0); maxPower(0.6)
 * })
 * runner.startAll()
 * </pre>
 *
 * <p><b>Safety.</b> Starting requires position bounds in the config
 * (or the explicit unbounded opt-out for free-spinning mechanisms).
 * Every tick checks, and aborts with power cut immediately on:
 * position outside the bounds, velocity over the cap, a stall
 * against a hard stop (power applied, no motion, after having
 * moved), a stalled calling loop (dt over the watchdog), or a
 * non-finite sensor reading. Each test also has a timeout, commands
 * are capped by max power/voltage, and {@link #abort()} (also wired
 * to the dashboard page's stop button) cuts power at once. Tests
 * drive open-loop: keep a hand near the stop button anyway, and
 * start the mechanism with room to travel in the test direction —
 * the runner does not reposition between tests.
 *
 * <p>Threading: {@code start*}/{@code abort} may be called from
 * another thread (the dashboard); {@code update} belongs on the
 * OpMode loop thread and is the only place tests advance.
 */
public class SysIdRunner {
    private final SysIdMechanism mechanism;
    private final SysIdConfig config;
    private final List<SysIdSample> samples = new ArrayList<>();
    private final Deque<Test> queue = new ArrayDeque<>();
    private SysIdListener listener;

    private SysIdState state = SysIdState.IDLE;
    private Test current;
    private double testElapsedSeconds;
    private double cooldownRemainingSeconds;
    private double commandedPower;
    private boolean hasMoved;
    private double stallSeconds;
    private int currentTestSampleCount;
    private SysIdAbortReason abortReason;
    private String abortDetail;
    private volatile long lastTickNanos;

    private static final class Test {
        final SysIdTestType type;
        final SysIdDirection direction;
        Test(SysIdTestType type, SysIdDirection direction) {
            this.type = type;
            this.direction = direction;
        }
    }

    public SysIdRunner(SysIdMechanism mechanism, SysIdConfig config) {
        this.mechanism = Objects.requireNonNull(mechanism, "mechanism");
        this.config = Objects.requireNonNull(config, "config");
    }

    public SysIdMechanism getMechanism() { return mechanism; }
    public SysIdConfig getConfig() { return config; }

    public synchronized void setListener(SysIdListener listener) {
        this.listener = listener;
    }

    // ---- starting ----

    /** The full suite: quasistatic forward/reverse, then dynamic forward/reverse. */
    public synchronized void startAll() {
        List<Test> tests = new ArrayList<>();
        tests.add(new Test(SysIdTestType.QUASISTATIC, SysIdDirection.FORWARD));
        tests.add(new Test(SysIdTestType.QUASISTATIC, SysIdDirection.REVERSE));
        tests.add(new Test(SysIdTestType.DYNAMIC, SysIdDirection.FORWARD));
        tests.add(new Test(SysIdTestType.DYNAMIC, SysIdDirection.REVERSE));
        startSequence(tests);
    }

    /** Quasistatic both directions (kS/kV). */
    public synchronized void startQuasistatic() {
        List<Test> tests = new ArrayList<>();
        tests.add(new Test(SysIdTestType.QUASISTATIC, SysIdDirection.FORWARD));
        tests.add(new Test(SysIdTestType.QUASISTATIC, SysIdDirection.REVERSE));
        startSequence(tests);
    }

    /** Dynamic both directions (kA). */
    public synchronized void startDynamic() {
        List<Test> tests = new ArrayList<>();
        tests.add(new Test(SysIdTestType.DYNAMIC, SysIdDirection.FORWARD));
        tests.add(new Test(SysIdTestType.DYNAMIC, SysIdDirection.REVERSE));
        startSequence(tests);
    }

    /** One test. */
    public synchronized void start(SysIdTestType type, SysIdDirection direction) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(direction, "direction");
        List<Test> tests = new ArrayList<>();
        tests.add(new Test(type, direction));
        startSequence(tests);
    }

    private void startSequence(List<Test> tests) {
        if (state == SysIdState.RUNNING || state == SysIdState.COOLDOWN) {
            throw new IllegalStateException(
                    "SysId sequence already running; abort() first");
        }
        if (!config.hasPositionBounds() && !config.isAllowUnboundedPosition()) {
            throw new IllegalStateException(
                    "SysId needs position bounds (SysIdConfig.positionBounds) "
                            + "or the explicit allowUnboundedPosition() opt-out "
                            + "for free-spinning mechanisms");
        }
        if (config.hasPositionBounds()) {
            double position = mechanism.getPosition();
            if (!Double.isFinite(position)
                    || position < config.getPositionMin()
                    || position > config.getPositionMax()) {
                throw new IllegalStateException("mechanism position " + position
                        + " is outside the SysId bounds [" + config.getPositionMin()
                        + ", " + config.getPositionMax() + "]; move it inside first");
            }
        }
        queue.clear();
        queue.addAll(tests);
        abortReason = null;
        abortDetail = null;
        beginNextTest();
    }

    private void beginNextTest() {
        current = queue.poll();
        if (current == null) {
            state = SysIdState.FINISHED;
            commandedPower = 0.0;
            mechanism.stopNow();
            if (listener != null) listener.onSequenceComplete(getData());
            return;
        }
        state = SysIdState.RUNNING;
        testElapsedSeconds = 0.0;
        hasMoved = false;
        stallSeconds = 0.0;
        currentTestSampleCount = 0;
        commandedPower = 0.0;
        if (listener != null) listener.onTestStart(current.type, current.direction);
    }

    // ---- running ----

    /**
     * Advances the sequence by one loop tick. Call once per loop with
     * the loop dt while {@link #isRunning()}; a no-op otherwise.
     */
    public synchronized void update(double dtSeconds) {
        lastTickNanos = System.nanoTime();
        if (state != SysIdState.RUNNING && state != SysIdState.COOLDOWN) return;
        if (!Double.isFinite(dtSeconds) || dtSeconds <= 0.0) return;
        try {
            if (dtSeconds > config.getMaxLoopDtSeconds()) {
                abortLocked(SysIdAbortReason.LOOP_STALLED,
                        "loop dt " + dtSeconds + "s exceeded watchdog "
                                + config.getMaxLoopDtSeconds() + "s");
                return;
            }
            if (state == SysIdState.COOLDOWN) {
                commandedPower = 0.0;
                mechanism.setPower(0.0);
                mechanism.update(dtSeconds);
                cooldownRemainingSeconds -= dtSeconds;
                if (cooldownRemainingSeconds <= 0.0) beginNextTest();
                return;
            }
            tickTest(dtSeconds);
        } catch (RuntimeException e) {
            abortLocked(SysIdAbortReason.MECHANISM_ERROR, String.valueOf(e));
        }
    }

    private void tickTest(double dtSeconds) {
        double positionBefore = mechanism.getPosition();
        double velocityBefore = mechanism.getVelocity();
        if (!Double.isFinite(positionBefore) || !Double.isFinite(velocityBefore)) {
            abortLocked(SysIdAbortReason.SENSOR_INVALID,
                    "position=" + positionBefore + " velocity=" + velocityBefore);
            return;
        }
        if (outsideBounds(positionBefore, velocityBefore)) {
            abortLocked(SysIdAbortReason.POSITION_BOUND,
                    "position " + positionBefore + " outside ["
                            + config.getPositionMin() + ", " + config.getPositionMax() + "]");
            return;
        }

        testElapsedSeconds += dtSeconds;
        double cap = config.powerCap();
        double magnitude;
        boolean rampComplete = false;
        if (current.type == SysIdTestType.QUASISTATIC) {
            magnitude = config.getQuasistaticRampRate() * testElapsedSeconds;
            if (magnitude >= cap) {
                magnitude = cap;
                rampComplete = true;
            }
        } else {
            magnitude = Math.min(config.getDynamicStepPower(), cap);
        }
        commandedPower = current.direction.sign() * magnitude;

        mechanism.setPower(commandedPower);
        mechanism.update(dtSeconds);

        double position = mechanism.getPosition();
        double velocity = mechanism.getVelocity();
        if (!Double.isFinite(position) || !Double.isFinite(velocity)) {
            abortLocked(SysIdAbortReason.SENSOR_INVALID,
                    "position=" + position + " velocity=" + velocity);
            return;
        }
        SysIdSample sample = new SysIdSample(current.type, current.direction,
                testElapsedSeconds, commandedPower,
                commandedPower * config.batteryVoltage(), position, velocity,
                mechanism.getPositionUnit(), mechanism.getVelocityUnit());
        samples.add(sample);
        currentTestSampleCount++;
        if (listener != null) listener.onSample(sample);

        if (outsideBounds(position, velocity)) {
            abortLocked(SysIdAbortReason.POSITION_BOUND,
                    "position " + position + " outside ["
                            + config.getPositionMin() + ", " + config.getPositionMax() + "]");
            return;
        }
        if (Double.isFinite(config.getMaxVelocity())
                && Math.abs(velocity) > config.getMaxVelocity()) {
            abortLocked(SysIdAbortReason.VELOCITY_LIMIT,
                    "velocity " + velocity + " over cap " + config.getMaxVelocity());
            return;
        }
        // Hard-stop stall: was moving, now is not, power still applied.
        if (Math.abs(velocity) > config.getStallVelocityThreshold()) {
            hasMoved = true;
            stallSeconds = 0.0;
        } else if (hasMoved
                && Math.abs(commandedPower) > config.getStallPowerThreshold()) {
            stallSeconds += dtSeconds;
            if (stallSeconds >= config.getStallTimeoutSeconds()) {
                abortLocked(SysIdAbortReason.STALL,
                        "power " + commandedPower + " applied but velocity "
                                + velocity + " for " + stallSeconds + "s (hard stop?)");
                return;
            }
        } else {
            stallSeconds = 0.0;
        }

        if (rampComplete
                || testElapsedSeconds >= config.timeoutSeconds(current.type)) {
            completeCurrentTest();
        }
    }

    private boolean outsideBounds(double position, double velocity) {
        if (!config.hasPositionBounds()) return false;
        double margin = config.getPositionBoundMargin();
        double min = config.getPositionMin() + (velocity < 0.0 ? margin : 0.0);
        double max = config.getPositionMax() - (velocity > 0.0 ? margin : 0.0);
        return position < min || position > max;
    }

    private void completeCurrentTest() {
        commandedPower = 0.0;
        mechanism.setPower(0.0);
        if (listener != null) {
            listener.onTestComplete(current.type, current.direction,
                    currentTestSampleCount);
        }
        if (queue.isEmpty()) {
            current = null;
            state = SysIdState.FINISHED;
            mechanism.stopNow();
            if (listener != null) listener.onSequenceComplete(getData());
        } else if (config.getCooldownSeconds() > 0.0) {
            state = SysIdState.COOLDOWN;
            cooldownRemainingSeconds = config.getCooldownSeconds();
        } else {
            beginNextTest();
        }
    }

    // ---- stopping ----

    /** Stops the sequence now and cuts power. Safe from any thread. */
    public synchronized void abort() {
        if (state == SysIdState.RUNNING || state == SysIdState.COOLDOWN) {
            abortLocked(SysIdAbortReason.USER, "aborted by user");
        }
    }

    private void abortLocked(SysIdAbortReason reason, String detail) {
        state = SysIdState.ABORTED;
        abortReason = reason;
        abortDetail = detail;
        commandedPower = 0.0;
        queue.clear();
        current = null;
        try {
            mechanism.stopNow();
        } catch (RuntimeException ignored) {
            // Cutting power must not throw over the abort itself.
        }
        if (listener != null) listener.onAbort(reason, detail);
    }

    /** Back to IDLE (stopping any sequence); logged samples are kept. */
    public synchronized void reset() {
        if (state == SysIdState.RUNNING || state == SysIdState.COOLDOWN) {
            abortLocked(SysIdAbortReason.USER, "reset");
        }
        state = SysIdState.IDLE;
        abortReason = null;
        abortDetail = null;
    }

    /** Discards logged samples. Not while running. */
    public synchronized void clearData() {
        if (state == SysIdState.RUNNING || state == SysIdState.COOLDOWN) {
            throw new IllegalStateException("cannot clear data while running");
        }
        samples.clear();
    }

    /**
     * Drives {@link #update(double)} in a tight loop until the
     * sequence ends — for simulations and tests, never for a real
     * mechanism (it would spin the loop as fast as the CPU allows).
     *
     * @return the final state
     */
    public SysIdState runToCompletion(double dtSeconds) {
        int guard = 0;
        while (isRunning()) {
            update(dtSeconds);
            if (++guard > 10_000_000) {
                throw new IllegalStateException("SysId sequence did not terminate");
            }
        }
        return getState();
    }

    // ---- results / status ----

    public synchronized SysIdData getData() {
        return new SysIdData(new ArrayList<>(samples));
    }

    public synchronized int getSampleCount() { return samples.size(); }

    /** Fits the logged data with default options (nominal voltage from the config). */
    public SysIdResult analyze() {
        return analyze(SysIdAnalyzer.options()
                .nominalVoltage(config.getNominalVoltage()).build());
    }

    public SysIdResult analyze(SysIdAnalyzer.Options options) {
        return SysIdAnalyzer.analyze(getData(), options);
    }

    public synchronized SysIdState getState() { return state; }

    public synchronized boolean isRunning() {
        return state == SysIdState.RUNNING || state == SysIdState.COOLDOWN;
    }

    /** Current test shape, or {@code null} when no test is driving. */
    public synchronized SysIdTestType getCurrentTestType() {
        return current == null ? null : current.type;
    }

    public synchronized SysIdDirection getCurrentDirection() {
        return current == null ? null : current.direction;
    }

    public synchronized double getTestElapsedSeconds() { return testElapsedSeconds; }
    public synchronized double getCommandedPower() { return commandedPower; }
    public synchronized SysIdAbortReason getAbortReason() { return abortReason; }
    public synchronized String getAbortDetail() { return abortDetail; }

    /**
     * Milliseconds since {@link #update(double)} was last called, or
     * -1 if never. The dashboard page uses this to warn when no OpMode
     * loop is ticking the runner (starting a test then does nothing
     * until a loop runs).
     */
    public long millisSinceLastTick() {
        long last = lastTickNanos;
        if (last == 0L) return -1L;
        return (System.nanoTime() - last) / 1_000_000L;
    }
}
