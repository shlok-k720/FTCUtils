package com.rmsftc.utils.power.caching;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.logger.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.DoubleConsumer;

/**
 * Photon-style write batching for motor/servo outputs, pure JVM:
 * queue values all loop, flush once, and only the writes that
 * matter reach the bus.
 *
 * <p>What PhotonCore (now SolversLib's {@code photon} module) does
 * and what this borrows:
 * <ul>
 *   <li><b>Cache tolerance + refresh-rate caps</b> per channel
 *       ({@link WriteChannel}): a value within tolerance of the last
 *       written value is skipped, and a channel writes at most once
 *       per refresh interval. Exact zero bypasses tolerance for
 *       motors/CR servos so stopping is never skipped. Non-finite
 *       values never write.</li>
 *   <li><b>Latest-wins coalescing:</b> queueing a channel twice
 *       before a flush writes only the newest value; the overwritten
 *       one is counted as coalesced.</li>
 *   <li><b>Per-kind parallel switches</b>
 *       ({@link #setParallelizeMotors}/{@link #setParallelizeServos},
 *       mirroring Photon's {@code PARALLELIZE_SERVOS}): with
 *       {@link #flushParallel(ExecutorService)}, channels on
 *       <em>different hubs</em> flush concurrently while channels on
 *       the same hub stay strictly ordered — the SDK holds a master
 *       lock per USB device, so same-hub threading only adds
 *       contention. Disable servo parallelizing when servos are
 *       powered by a REV Servo Hub / Servo Power Module or anything
 *       not on a USB-connected hub, exactly as Photon warns.</li>
 * </ul>
 *
 * <p>What this deliberately does <em>not</em> do: Photon's core
 * trick is reaching into SDK internals so a Lynx write does not
 * wait for its acknowledgement. That needs FTC SDK types and
 * reflection, so it cannot live in this pure-JVM module, and it
 * requires USB hub-to-hub cabling instead of RS485. The savings
 * here come from sending fewer writes, not from un-acknowledging
 * them; {@link FlushResult#getEstimatedSavedMillis()} estimates
 * them at {@link #setEstimatedMillisPerWrite(double)} per avoided
 * write (~2 ms UART / ~3 ms USB per Lynx command is the usual
 * figure).
 *
 * <pre>
 * WriteCoalescer writes = new WriteCoalescer();
 * writes.register(WriteChannel.of("fl", WriteKind.MOTOR, "control", fl::setPower));
 * writes.register(WriteChannel.builder("claw", WriteKind.SERVO, "expansion", claw::setPosition)
 *         .tolerance(0.002).maxRefreshHz(50).build());
 * // in the loop, wherever you would have called setPower/setPosition:
 * writes.queue("fl", drivePower);
 * writes.queue("claw", clawPosition);
 * // once, at the end of the loop:
 * writes.flush();
 * </pre>
 *
 * <p>A throwing writer is caught, counted, logged, and its value
 * stays queued for the next flush; other channels still write.
 * Thread-safe for queueing; call {@code flush} from one loop thread.
 */
public final class WriteCoalescer {

    private static final class ChannelState {
        final WriteChannel channel;
        double lastWritten = Double.NaN;
        double pendingValue = Double.NaN;
        boolean hasPending;
        boolean forcePending;
        long lastWriteNanos = Long.MIN_VALUE;
        long queued;
        long written;
        long coalesced;
        long skippedTolerance;
        long deferredRefreshCap;
        long failures;

        ChannelState(WriteChannel channel) { this.channel = channel; }

        WriteChannelStats snapshot() {
            return new WriteChannelStats(channel.getName(),
                    channel.getKind(), channel.getHub(), lastWritten,
                    pendingValue, hasPending, queued, written, coalesced,
                    skippedTolerance, deferredRefreshCap, failures);
        }
    }

    private final Clock clock;
    private final Map<String, ChannelState> channels = new LinkedHashMap<>();
    private boolean parallelizeMotors = true;
    private boolean parallelizeServos = true;
    private double estimatedMillisPerWrite = 2.0;
    private long totalFlushes;
    private long coalescedAtLastFlush;
    private FlushResult lastResult;

    public WriteCoalescer() { this(null); }

    /** {@code clock == null} uses the shared core clock. */
    public WriteCoalescer(Clock clock) { this.clock = clock; }

    // ---- registration ------------------------------------------------

    public synchronized WriteCoalescer register(WriteChannel channel) {
        Objects.requireNonNull(channel, "channel");
        if (channels.containsKey(channel.getName())) {
            throw new IllegalArgumentException(
                    "channel already registered: " + channel.getName());
        }
        channels.put(channel.getName(), new ChannelState(channel));
        return this;
    }

    public WriteCoalescer register(String name, WriteKind kind, String hub,
                                   DoubleConsumer writer) {
        return register(WriteChannel.of(name, kind, hub, writer));
    }

    // Kind-named registration: writes.motor("fl", "control", fl::setPower)
    // instead of writes.register(WriteChannel.of(...)).

    public WriteCoalescer motor(String name, DoubleConsumer writer) {
        return register(WriteChannel.motor(name, writer));
    }

    public WriteCoalescer motor(String name, String hub,
                                DoubleConsumer writer) {
        return register(WriteChannel.motor(name, hub, writer));
    }

    public WriteCoalescer servo(String name, DoubleConsumer writer) {
        return register(WriteChannel.servo(name, writer));
    }

    public WriteCoalescer servo(String name, String hub,
                                DoubleConsumer writer) {
        return register(WriteChannel.servo(name, hub, writer));
    }

    /** Servo with cache tolerance and refresh-rate cap. */
    public WriteCoalescer servo(String name, String hub, double tolerance,
                                double maxRefreshHz,
                                DoubleConsumer writer) {
        return register(WriteChannel
                .builder(name, WriteKind.SERVO, hub, writer)
                .tolerance(tolerance).maxRefreshHz(maxRefreshHz).build());
    }

    public WriteCoalescer crServo(String name, DoubleConsumer writer) {
        return register(WriteChannel.crServo(name, writer));
    }

    public WriteCoalescer crServo(String name, String hub,
                                  DoubleConsumer writer) {
        return register(WriteChannel.crServo(name, hub, writer));
    }

    public synchronized boolean unregister(String name) {
        return channels.remove(name) != null;
    }

    public synchronized boolean isRegistered(String name) {
        return channels.containsKey(name);
    }

    public synchronized int size() { return channels.size(); }

    // ---- Photon-style switches ----------------------------------------

    /** Whether motor channels may flush in parallel across hubs. */
    public synchronized void setParallelizeMotors(boolean enabled) {
        this.parallelizeMotors = enabled;
    }

    public synchronized boolean isParallelizeMotors() {
        return parallelizeMotors;
    }

    /**
     * Whether servo channels may flush in parallel across hubs.
     * Turn this off when servos are powered by a REV Servo Hub,
     * Servo Power Modules, or other non-USB devices (Photon's
     * {@code PARALLELIZE_SERVOS} warning).
     */
    public synchronized void setParallelizeServos(boolean enabled) {
        this.parallelizeServos = enabled;
    }

    public synchronized boolean isParallelizeServos() {
        return parallelizeServos;
    }

    /**
     * Both Photon parallel switches in one chainable call; see
     * {@link #setParallelizeMotors} / {@link #setParallelizeServos}.
     */
    public WriteCoalescer parallelize(boolean motors, boolean servos) {
        setParallelizeMotors(motors);
        setParallelizeServos(servos);
        return this;
    }

    /** Assumed bus cost of one write, for saved-time estimates. */
    public synchronized void setEstimatedMillisPerWrite(double millis) {
        if (!Double.isFinite(millis) || millis < 0) {
            throw new IllegalArgumentException(
                    "estimatedMillisPerWrite must be finite and >= 0");
        }
        this.estimatedMillisPerWrite = millis;
    }

    public synchronized double getEstimatedMillisPerWrite() {
        return estimatedMillisPerWrite;
    }

    private boolean parallelizable(WriteKind kind) {
        switch (kind) {
            case MOTOR:
            case CR_SERVO:
                return parallelizeMotors;
            case SERVO:
                return parallelizeServos;
            default:
                return false;
        }
    }

    // ---- queueing ------------------------------------------------------

    /**
     * Queues the newest desired value for a channel. Returns false
     * (and queues nothing) for a non-finite value — the channel
     * holds its last good value. Unknown channel names throw:
     * a typo'd name silently dropping drive power is worse.
     */
    public synchronized boolean queue(String name, double value) {
        return queueInternal(name, value, false);
    }

    /** Like {@link #queue}, but the next flush writes it regardless
     *  of tolerance and refresh cap. */
    public synchronized boolean queueForce(String name, double value) {
        return queueInternal(name, value, true);
    }

    private boolean queueInternal(String name, double value, boolean force) {
        ChannelState state = channels.get(name);
        if (state == null) {
            throw new IllegalArgumentException("unknown channel: " + name);
        }
        if (!Double.isFinite(value)) {
            return false;
        }
        if (state.hasPending) {
            state.coalesced++;
        }
        state.pendingValue = value;
        state.hasPending = true;
        state.forcePending = force;
        state.queued++;
        return true;
    }

    /** Drops a channel's pending value without writing it. */
    public synchronized boolean dropPending(String name) {
        ChannelState state = channels.get(name);
        if (state == null || !state.hasPending) {
            return false;
        }
        state.hasPending = false;
        state.forcePending = false;
        state.pendingValue = Double.NaN;
        return true;
    }

    /**
     * Forgets what was last written (one channel, or all): the next
     * queued value always writes. Use after anything changed the
     * hardware behind this coalescer's back.
     */
    public synchronized void invalidate(String name) {
        ChannelState state = channels.get(name);
        if (state != null) {
            state.lastWritten = Double.NaN;
            state.lastWriteNanos = Long.MIN_VALUE;
        }
    }

    public synchronized void invalidateAll() {
        for (ChannelState state : channels.values()) {
            state.lastWritten = Double.NaN;
            state.lastWriteNanos = Long.MIN_VALUE;
        }
    }

    // ---- flushing --------------------------------------------------------

    /** Writes every due pending value, hub by hub, in priority order. */
    public FlushResult flush() {
        return flushInternal(false, null);
    }

    /** Like {@link #flush()}, ignoring tolerance and refresh caps. */
    public FlushResult flushForce() {
        return flushInternal(true, null);
    }

    /**
     * Flushes hubs concurrently on {@code executor} (same-hub
     * channels stay ordered; non-parallelizable kinds flush on the
     * calling thread first). Only helps with 2+ USB-connected hubs;
     * with one hub this is {@link #flush()} with extra steps.
     */
    public FlushResult flushParallel(ExecutorService executor) {
        Objects.requireNonNull(executor, "executor");
        return flushInternal(false, executor);
    }

    private FlushResult flushInternal(boolean forceAll,
                                      ExecutorService executor) {
        long startNanos = nowNanos();
        List<ChannelState> pending = new ArrayList<>();
        boolean parMotors;
        boolean parServos;
        double estPerWrite;
        synchronized (this) {
            parMotors = parallelizeMotors;
            parServos = parallelizeServos;
            estPerWrite = estimatedMillisPerWrite;
            for (ChannelState state : channels.values()) {
                if (state.hasPending) {
                    pending.add(state);
                }
            }
        }
        Collections.sort(pending, new Comparator<ChannelState>() {
            @Override public int compare(ChannelState a, ChannelState b) {
                int hub = a.channel.getHub().compareTo(b.channel.getHub());
                if (hub != 0) {
                    return hub;
                }
                return Integer.compare(b.channel.getPriority(),
                        a.channel.getPriority());
            }
        });

        List<String> written = Collections.synchronizedList(new ArrayList<>());
        List<String> skipped = Collections.synchronizedList(new ArrayList<>());
        List<String> deferred = Collections.synchronizedList(new ArrayList<>());
        List<String> failed = Collections.synchronizedList(new ArrayList<>());
        // Group consecutive same-hub channels; groups are the unit
        // of parallelism, order inside a group is preserved.
        List<List<ChannelState>> hubGroups = new ArrayList<>();
        for (ChannelState state : pending) {
            if (hubGroups.isEmpty()
                    || !hubGroups.get(hubGroups.size() - 1).get(0)
                            .channel.getHub().equals(state.channel.getHub())) {
                hubGroups.add(new ArrayList<>());
            }
            hubGroups.get(hubGroups.size() - 1).add(state);
        }

        List<Future<?>> futures = new ArrayList<>();
        for (List<ChannelState> group : hubGroups) {
            boolean groupParallel = executor != null && group.stream()
                    .allMatch(s -> (s.channel.getKind() == WriteKind.MOTOR
                            || s.channel.getKind() == WriteKind.CR_SERVO)
                            ? parMotors
                            : s.channel.getKind() == WriteKind.SERVO
                                    && parServos);
            Runnable work = () -> {
                for (ChannelState state : group) {
                    flushOne(state, forceAll, written, skipped, deferred,
                            failed);
                }
            };
            if (groupParallel && hubGroups.size() > 1) {
                futures.add(executor.submit(work));
            } else {
                work.run();
            }
        }
        for (Future<?> future : futures) {
            try {
                future.get();
            } catch (Exception e) {
                Logger.error("WriteCoalescer", "parallel flush failed", e);
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        long coalescedTotal = 0;
        int coalescedThisFlush;
        synchronized (this) {
            totalFlushes++;
            for (ChannelState state : channels.values()) {
                coalescedTotal += state.coalesced;
            }
            coalescedThisFlush =
                    (int) (coalescedTotal - coalescedAtLastFlush);
            coalescedAtLastFlush = coalescedTotal;
        }
        double saved = (skipped.size() + coalescedThisFlush) * estPerWrite;
        FlushResult result = new FlushResult(written, skipped, deferred,
                failed, coalescedThisFlush,
                (nowNanos() - startNanos) / 1e6, saved);
        synchronized (this) {
            lastResult = result;
        }
        return result;
    }

    private void flushOne(ChannelState state, boolean forceAll,
                          List<String> written, List<String> skipped,
                          List<String> deferred, List<String> failed) {
        double value;
        boolean force;
        synchronized (this) {
            if (!state.hasPending) {
                return;
            }
            value = state.pendingValue;
            force = forceAll || state.forcePending;
            if (!force && !Double.isNaN(state.lastWritten)) {
                boolean zeroBypass = state.channel.isZeroBypass()
                        && value == 0.0 && state.lastWritten != 0.0;
                if (!zeroBypass
                        && Math.abs(value - state.lastWritten)
                                <= state.channel.getTolerance()) {
                    state.hasPending = false;
                    state.forcePending = false;
                    state.skippedTolerance++;
                    skipped.add(state.channel.getName());
                    return;
                }
                double minInterval = state.channel.getMinIntervalMillis();
                if (!zeroBypass && minInterval > 0
                        && state.lastWriteNanos != Long.MIN_VALUE
                        && (nowNanos() - state.lastWriteNanos) / 1e6
                                < minInterval) {
                    state.deferredRefreshCap++;
                    deferred.add(state.channel.getName());
                    return; // stays pending; newest value not lost
                }
            }
        }
        try {
            state.channel.getWriter().accept(value);
        } catch (Throwable t) {
            synchronized (this) {
                state.failures++;
            }
            failed.add(state.channel.getName());
            Logger.error("WriteCoalescer",
                    "writer '" + state.channel.getName() + "' threw", t);
            return; // stays pending for retry
        }
        synchronized (this) {
            state.lastWritten = value;
            state.lastWriteNanos = nowNanos();
            state.written++;
            // A newer value queued while the writer ran stays pending.
            if (state.hasPending && state.pendingValue == value) {
                state.hasPending = false;
                state.forcePending = false;
            }
        }
        written.add(state.channel.getName());
    }

    // ---- introspection ---------------------------------------------------

    public synchronized WriteChannelStats getChannel(String name) {
        ChannelState state = channels.get(name);
        return state == null ? null : state.snapshot();
    }

    public synchronized List<WriteChannelStats> snapshot() {
        List<WriteChannelStats> out = new ArrayList<>();
        for (ChannelState state : channels.values()) {
            out.add(state.snapshot());
        }
        return out;
    }

    public synchronized long getTotalFlushes() { return totalFlushes; }
    public synchronized FlushResult getLastResult() { return lastResult; }

    public synchronized long getTotalWritten() {
        long total = 0;
        for (ChannelState s : channels.values()) total += s.written;
        return total;
    }

    public synchronized long getTotalSuppressed() {
        long total = 0;
        for (ChannelState s : channels.values()) {
            total += s.coalesced + s.skippedTolerance;
        }
        return total;
    }

    /** One telemetry line. */
    public synchronized String summary() {
        return String.format(Locale.ROOT,
                "Writes %d channel(s) flushes %d written %d suppressed %d",
                channels.size(), totalFlushes, getTotalWritten(),
                getTotalSuppressed());
    }

    /** Clears pending values and statistics; registrations stay. */
    public synchronized void reset() {
        totalFlushes = 0;
        coalescedAtLastFlush = 0;
        lastResult = null;
        for (ChannelState state : channels.values()) {
            state.hasPending = false;
            state.forcePending = false;
            state.pendingValue = Double.NaN;
            state.lastWritten = Double.NaN;
            state.lastWriteNanos = Long.MIN_VALUE;
            state.queued = 0;
            state.written = 0;
            state.coalesced = 0;
            state.skippedTolerance = 0;
            state.deferredRefreshCap = 0;
            state.failures = 0;
        }
    }

    private long nowNanos() {
        Clock c = clock != null ? clock : Clock.getInstance();
        return c.nowNanos();
    }
}
