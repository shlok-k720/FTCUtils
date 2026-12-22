package com.rmsftc.utils.power;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.logger.Logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * Watches battery voltage and decides whether the robot is in a
 * brownout: {@link BrownoutState#NORMAL} / {@code WARNING} /
 * {@code CRITICAL}, with smoothing, confirmation samples, and
 * recovery hysteresis so the state means something instead of
 * flapping on every current spike (see {@link BrownoutConfig}).
 *
 * <pre>
 * BrownoutDetector brownout = new BrownoutDetector(() -&gt; voltage.getVoltage());
 * brownout.addListener(event -&gt; telemetry.addLine(event.line()));
 * // in the loop:
 * BrownoutState state = brownout.update();
 * double scale = brownout.derateFactor();   // 1.0 / 0.75 / 0.45 by default
 * </pre>
 *
 * <p>Recovery is stepwise: CRITICAL steps back to WARNING first,
 * then NORMAL, each after {@code recoverySamples} samples above
 * that threshold plus hysteresis. Worsening can jump straight to
 * CRITICAL when voltage collapses.
 *
 * <p>Also tracks min/max/mean voltage, the fastest sag rate
 * (volts/second, from the smoothed trace), time spent in each
 * state, invalid (ignored) samples, and a bounded event history —
 * the numbers you want after a match to tune thresholds.
 * Transitions are logged through {@link Logger} (warn/error on
 * worsening, info on recovery).
 *
 * <p>Thread-safe; listeners run outside the lock on the updating
 * thread.
 */
public final class BrownoutDetector {
    /** Events kept in {@link #getHistory()}. */
    public static final int HISTORY_CAPACITY = 64;

    private final BrownoutConfig config;
    private final Clock clock;
    private final DoubleSupplier voltageSupplier;
    private final List<BrownoutListener> listeners = new ArrayList<>();
    private final Deque<BrownoutEvent> history = new ArrayDeque<>();

    private BrownoutState state = BrownoutState.NORMAL;
    private BrownoutState pendingState;
    private int pendingCount;
    private double lastVoltage = Double.NaN;
    private double smoothedVoltage = Double.NaN;
    private double minVoltage = Double.POSITIVE_INFINITY;
    private double maxVoltage = Double.NEGATIVE_INFINITY;
    private double voltageSum;
    private long sampleCount;
    private long invalidSampleCount;
    private double sagRateVoltsPerSecond;
    private double maxSagRateVoltsPerSecond;
    private long lastSampleNanos = -1;
    private long stateSinceNanos = -1;
    private final long[] stateNanos = new long[BrownoutState.values().length];
    private long transitionCount;
    private long brownoutEpisodeCount;

    /** Default config, shared clock, no supplier: call {@link #update(double)}. */
    public BrownoutDetector() {
        this(BrownoutConfig.defaults(), null, null);
    }

    /** Default config reading voltage from {@code voltageSupplier}. */
    public BrownoutDetector(DoubleSupplier voltageSupplier) {
        this(BrownoutConfig.defaults(), null, voltageSupplier);
    }

    public BrownoutDetector(BrownoutConfig config) {
        this(config, null, null);
    }

    /**
     * Full form. {@code clock == null} uses the shared core clock;
     * {@code voltageSupplier == null} means samples arrive through
     * {@link #update(double)}.
     */
    public BrownoutDetector(BrownoutConfig config, Clock clock,
                            DoubleSupplier voltageSupplier) {
        this.config = Objects.requireNonNull(config, "config");
        this.clock = clock;
        this.voltageSupplier = voltageSupplier;
    }

    public BrownoutConfig getConfig() { return config; }

    public void addListener(BrownoutListener listener) {
        synchronized (this) {
            listeners.add(Objects.requireNonNull(listener, "listener"));
        }
    }

    /** Chainable {@link #addListener}. */
    public BrownoutDetector listener(BrownoutListener listener) {
        addListener(listener);
        return this;
    }

    public boolean removeListener(BrownoutListener listener) {
        synchronized (this) {
            return listeners.remove(listener);
        }
    }

    /**
     * Samples the voltage supplier once. Throws if no supplier was
     * given — use {@link #update(double)} then.
     */
    public BrownoutState update() {
        if (voltageSupplier == null) {
            throw new IllegalStateException(
                    "no voltage supplier; call update(voltage)");
        }
        return update(voltageSupplier.getAsDouble());
    }

    /**
     * Feeds one voltage sample and returns the (possibly unchanged)
     * state. Invalid samples (non-finite or outside the configured
     * validity window) are counted and ignored.
     */
    public BrownoutState update(double voltage) {
        BrownoutEvent event = null;
        List<BrownoutListener> toNotify = null;
        BrownoutState result;
        synchronized (this) {
            long now = nowNanos();
            if (stateSinceNanos < 0) {
                stateSinceNanos = now;
            }
            if (!isValid(voltage)) {
                invalidSampleCount++;
                return state;
            }
            if (lastSampleNanos >= 0 && now > lastSampleNanos
                    && !Double.isNaN(smoothedVoltage)) {
                double dtSeconds = (now - lastSampleNanos) / 1e9;
                double next = smoothedVoltage
                        + config.getSmoothingAlpha()
                        * (voltage - smoothedVoltage);
                sagRateVoltsPerSecond =
                        (smoothedVoltage - next) / dtSeconds;
                if (sagRateVoltsPerSecond > maxSagRateVoltsPerSecond) {
                    maxSagRateVoltsPerSecond = sagRateVoltsPerSecond;
                }
            }
            lastSampleNanos = now;
            lastVoltage = voltage;
            smoothedVoltage = Double.isNaN(smoothedVoltage)
                    ? voltage
                    : smoothedVoltage + config.getSmoothingAlpha()
                            * (voltage - smoothedVoltage);
            minVoltage = Math.min(minVoltage, voltage);
            maxVoltage = Math.max(maxVoltage, voltage);
            voltageSum += voltage;
            sampleCount++;

            BrownoutState target = targetState(smoothedVoltage);
            if (target == state) {
                pendingState = null;
                pendingCount = 0;
            } else {
                if (target == pendingState) {
                    pendingCount++;
                } else {
                    pendingState = target;
                    pendingCount = 1;
                }
                int needed = target.ordinal() > state.ordinal()
                        ? config.getConfirmSamples()
                        : config.getRecoverySamples();
                if (pendingCount >= needed) {
                    event = transition(target, voltage, now);
                    pendingState = null;
                    pendingCount = 0;
                    toNotify = new ArrayList<>(listeners);
                }
            }
            result = state;
        }
        if (event != null) {
            logTransition(event);
            for (BrownoutListener listener : toNotify) {
                try {
                    listener.onTransition(event);
                } catch (Throwable t) {
                    Logger.error("Brownout",
                            "listener threw on " + event.line(), t);
                }
            }
        }
        return result;
    }

    /**
     * Where the smoothed voltage says the state should be, applying
     * hysteresis only when recovering (worsening uses the raw
     * thresholds; recovery must clear threshold + hysteresis and
     * steps down one level at a time).
     */
    private BrownoutState targetState(double smoothed) {
        if (smoothed < config.getCriticalVoltage()) {
            return BrownoutState.CRITICAL;
        }
        if (state == BrownoutState.CRITICAL) {
            // Stepwise recovery: CRITICAL only ever steps to
            // WARNING, however healthy the voltage looks now; the
            // next confirmed samples take it to NORMAL.
            return smoothed < config.getCriticalVoltage()
                    + config.getRecoveryHysteresisVolts()
                    ? BrownoutState.CRITICAL
                    : BrownoutState.WARNING;
        }
        if (smoothed < config.getWarnVoltage()) {
            // From CRITICAL this is the one-step recovery to WARNING.
            return BrownoutState.WARNING;
        }
        if (state != BrownoutState.NORMAL
                && smoothed < config.getWarnVoltage()
                        + config.getRecoveryHysteresisVolts()) {
            return BrownoutState.WARNING;
        }
        return BrownoutState.NORMAL;
    }

    private BrownoutEvent transition(BrownoutState target, double voltage,
                                     long now) {
        stateNanos[state.ordinal()] += Math.max(0, now - stateSinceNanos);
        stateSinceNanos = now;
        BrownoutEvent event = new BrownoutEvent(
                state, target, voltage, smoothedVoltage, now);
        if (state == BrownoutState.NORMAL && target.isBrownout()) {
            brownoutEpisodeCount++;
        }
        state = target;
        transitionCount++;
        history.addLast(event);
        while (history.size() > HISTORY_CAPACITY) {
            history.removeFirst();
        }
        return event;
    }

    private void logTransition(BrownoutEvent event) {
        if (event.getToState() == BrownoutState.CRITICAL) {
            Logger.error("Brownout", event.line());
        } else if (event.isWorsening()) {
            Logger.warn("Brownout", event.line());
        } else {
            Logger.info("Brownout", event.line());
        }
    }

    private boolean isValid(double voltage) {
        return Double.isFinite(voltage)
                && voltage >= config.getMinValidVoltage()
                && voltage <= config.getMaxValidVoltage();
    }

    private long nowNanos() {
        Clock c = clock != null ? clock : Clock.getInstance();
        return c.nowNanos();
    }

    public synchronized BrownoutState getState() { return state; }
    public synchronized boolean isBrownout() { return state.isBrownout(); }
    /** Current derate multiplier from the config (1.0 when normal). */
    public synchronized double derateFactor() {
        return config.derateFactorFor(state);
    }
    /** Last raw valid sample, NaN before the first. */
    public synchronized double getVoltage() { return lastVoltage; }
    /** Smoothed voltage thresholds compare against, NaN before the first sample. */
    public synchronized double getSmoothedVoltage() { return smoothedVoltage; }
    public synchronized double getMinVoltage() {
        return sampleCount == 0 ? Double.NaN : minVoltage;
    }
    public synchronized double getMaxVoltage() {
        return sampleCount == 0 ? Double.NaN : maxVoltage;
    }
    public synchronized double getMeanVoltage() {
        return sampleCount == 0 ? Double.NaN : voltageSum / sampleCount;
    }
    public synchronized long getSampleCount() { return sampleCount; }
    public synchronized long getInvalidSampleCount() {
        return invalidSampleCount;
    }
    /**
     * Latest sag rate in volts/second (positive = voltage falling),
     * from the smoothed trace.
     */
    public synchronized double getSagRateVoltsPerSecond() {
        return sagRateVoltsPerSecond;
    }
    public synchronized double getMaxSagRateVoltsPerSecond() {
        return maxSagRateVoltsPerSecond;
    }
    /** True when sagging faster than the configured warn rate. */
    public synchronized boolean isSaggingFast() {
        double warn = config.getSagRateWarnVoltsPerSecond();
        return warn > 0 && sagRateVoltsPerSecond > warn;
    }
    public synchronized long getTransitionCount() { return transitionCount; }
    /** Times the state left NORMAL (one per brownout episode). */
    public synchronized long getBrownoutEpisodeCount() {
        return brownoutEpisodeCount;
    }
    /** Seconds spent in {@code s}, including the current stint. */
    public synchronized double secondsInState(BrownoutState s) {
        long nanos = stateNanos[s.ordinal()];
        if (s == state && stateSinceNanos >= 0) {
            nanos += Math.max(0, nowNanos() - stateSinceNanos);
        }
        return nanos / 1e9;
    }
    /** Most recent transitions, oldest first, bounded. */
    public synchronized List<BrownoutEvent> getHistory() {
        return Collections.unmodifiableList(new ArrayList<>(history));
    }
    public synchronized BrownoutEvent getLastEvent() {
        return history.peekLast();
    }

    /** One telemetry line, e.g. {@code Brownout WARNING 11.20V (min 10.90V, derate 0.75)}. */
    public synchronized String summary() {
        if (sampleCount == 0) {
            return "Brownout: no samples yet";
        }
        return String.format(Locale.ROOT,
                "Brownout %s %.2fV (smoothed %.2fV, min %.2fV, derate %.2f, episodes %d)",
                state, lastVoltage, smoothedVoltage, minVoltage,
                derateFactor(), brownoutEpisodeCount);
    }

    /** Back to NORMAL with cleared statistics and history. Listeners stay. */
    public synchronized void reset() {
        state = BrownoutState.NORMAL;
        pendingState = null;
        pendingCount = 0;
        lastVoltage = Double.NaN;
        smoothedVoltage = Double.NaN;
        minVoltage = Double.POSITIVE_INFINITY;
        maxVoltage = Double.NEGATIVE_INFINITY;
        voltageSum = 0;
        sampleCount = 0;
        invalidSampleCount = 0;
        sagRateVoltsPerSecond = 0;
        maxSagRateVoltsPerSecond = 0;
        lastSampleNanos = -1;
        stateSinceNanos = -1;
        for (int i = 0; i < stateNanos.length; i++) {
            stateNanos[i] = 0;
        }
        transitionCount = 0;
        brownoutEpisodeCount = 0;
        history.clear();
    }
}
