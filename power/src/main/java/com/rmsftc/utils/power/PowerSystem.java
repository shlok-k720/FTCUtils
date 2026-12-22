package com.rmsftc.utils.power;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.power.caching.BulkReadCache;
import com.rmsftc.utils.power.caching.FlushResult;
import com.rmsftc.utils.power.caching.WriteCoalescer;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * One object holding the robot's whole power picture: the
 * {@link BrownoutDetector}, the {@link CurrentBudget}, the
 * {@link LoopProfiler}, the {@link HardwareScheduler}, the
 * Photon-style {@link WriteCoalescer}, and the
 * {@link BulkReadCache}, wired
 * together so a brownout automatically derates the current budget.
 *
 * <p>The short way — {@link #builder()} for wiring, chainable
 * facade methods for the loop, defaults everywhere else:
 * <pre>
 * PowerSystem power = PowerSystem.builder()
 *         .voltageSupplier(() -&gt; voltage.getVoltage())
 *         .consumer("drive", CurrentPriority.CRITICAL, 12)
 *         .consumer("shooter", CurrentPriority.HIGH)
 *         .read("encoders", () -&gt; readEncoders())      // every loop
 *         .write("servos", 2, () -&gt; writeServos())     // every 2nd loop
 *         .motor("drive", "control", drive::setPower)
 *         .loopBudgetMillis(20)
 *         .build();
 *
 * // every loop: bulk snapshot + brownout/derate + due tasks,
 * // then your body, then queued writes flush (even on throw):
 * power.runLoop(() -&gt; {
 *     power.requestPower("drive", drivePower, 9.6)
 *          .request("shooter", shooterAmps)
 *          .allocate();
 *     power.queueScaled("drive", drivePower);
 * });
 * telemetry.addLine(power.summary());
 * </pre>
 *
 * <p>Every facade method delegates to one of the parts
 * ({@link #brownout()}, {@link #budget()}, {@link #profiler()},
 * {@link #scheduler()}, {@link #writes()}, {@link #bulkReads()}),
 * which stay fully accessible for anything the facade does not
 * cover. Registration/config facade methods return {@code this}
 * so wiring chains in one expression; the older void setters
 * ({@link #setVoltageSupplier}, {@link #setAutoDerate}) are
 * unchanged.
 *
 * <p>{@link #loop()} order: profiler loop-start (period timing),
 * voltage sample → brownout state → budget derate, then due
 * hardware tasks. It does <em>not</em> refresh bulk reads or flush
 * writes — {@link #refreshAndLoop()} / {@link #endLoop()} add
 * those, and {@link #runLoop(Runnable)} is the whole template.
 * Section timing inside the loop is still yours
 * ({@code power.measure("vision", ...)}).
 *
 * <p>{@link #shared()} is the process-wide instance the dashboard
 * {@code PowerPage} / {@code LoopSchedulerPage} show by default;
 * construct your own for tests or an isolated subsystem and pass it
 * to the pages explicitly. All parts share one clock (the
 * shared core {@code Clock} unless one is given).
 *
 * <p>Automatic derating can be turned off
 * ({@link #setAutoDerate(boolean)}) if you would rather drive
 * {@code budget().setDerateFactor(...)} yourself; the brownout
 * detector still tracks and logs.
 */
public final class PowerSystem {
    private static volatile PowerSystem shared;

    private final BrownoutDetector brownout;
    private final CurrentBudget budget;
    private final LoopProfiler profiler;
    private final HardwareScheduler scheduler;
    private final WriteCoalescer writes;
    private final BulkReadCache bulkReads;
    private volatile DoubleSupplier voltageSupplier;
    private volatile boolean autoDerate = true;

    /** Defaults everywhere, shared clock. */
    public PowerSystem() {
        this(null, BrownoutConfig.defaults(),
                CurrentBudget.DEFAULT_BUDGET_AMPS);
    }

    /** Explicit clock (tests: a fake), default tuning. */
    public PowerSystem(Clock clock) {
        this(clock, BrownoutConfig.defaults(),
                CurrentBudget.DEFAULT_BUDGET_AMPS);
    }

    public PowerSystem(Clock clock, BrownoutConfig brownoutConfig,
                       double budgetAmps) {
        this.brownout = new BrownoutDetector(
                Objects.requireNonNull(brownoutConfig, "brownoutConfig"),
                clock, null);
        this.budget = new CurrentBudget(budgetAmps, clock);
        this.profiler = new LoopProfiler(clock);
        this.scheduler = new HardwareScheduler(clock);
        this.writes = new WriteCoalescer(clock);
        this.bulkReads = new BulkReadCache(clock);
    }

    /** Assembles a system from existing parts. */
    public PowerSystem(BrownoutDetector brownout, CurrentBudget budget,
                       LoopProfiler profiler,
                       HardwareScheduler scheduler) {
        this(brownout, budget, profiler, scheduler,
                new WriteCoalescer(), new BulkReadCache());
    }

    /** Assembles a system from existing parts, writes and bulk reads included. */
    public PowerSystem(BrownoutDetector brownout, CurrentBudget budget,
                       LoopProfiler profiler,
                       HardwareScheduler scheduler,
                       WriteCoalescer writes, BulkReadCache bulkReads) {
        this.brownout = Objects.requireNonNull(brownout, "brownout");
        this.budget = Objects.requireNonNull(budget, "budget");
        this.profiler = Objects.requireNonNull(profiler, "profiler");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.writes = Objects.requireNonNull(writes, "writes");
        this.bulkReads = Objects.requireNonNull(bulkReads, "bulkReads");
    }

    /** Defaults everywhere, reading voltage from {@code voltageSupplier}. */
    public static PowerSystem create(DoubleSupplier voltageSupplier) {
        return new PowerSystem().withVoltageSupplier(voltageSupplier);
    }

    /** Chainable wiring for the common case; see the class example. */
    public static Builder builder() {
        return new Builder();
    }

    /** The process-wide system the dashboard power pages show by default. */
    public static PowerSystem shared() {
        PowerSystem current = shared;
        if (current == null) {
            synchronized (PowerSystem.class) {
                current = shared;
                if (current == null) {
                    current = new PowerSystem();
                    shared = current;
                }
            }
        }
        return current;
    }

    /**
     * The {@link #shared()} system, with its voltage supplier set —
     * the one-line OpMode init. Calling it again replaces the
     * supplier (registrations and tuning stay).
     */
    public static PowerSystem shared(DoubleSupplier voltageSupplier) {
        return shared().withVoltageSupplier(voltageSupplier);
    }

    /** Replaces the shared system (tests, a fresh OpMode wiring). */
    public static void setShared(PowerSystem system) {
        synchronized (PowerSystem.class) {
            shared = system;
        }
    }

    /** Forgets the shared system; the next {@link #shared()} builds a fresh one. */
    public static void resetShared() {
        setShared(null);
    }

    public BrownoutDetector brownout() { return brownout; }
    public CurrentBudget budget() { return budget; }
    public LoopProfiler profiler() { return profiler; }
    public HardwareScheduler scheduler() { return scheduler; }
    /** Photon-style coalesced motor/servo writes; flush once per loop. */
    public WriteCoalescer writes() { return writes; }
    /** Manual bulk-read snapshot; refresh once at the top of the loop. */
    public BulkReadCache bulkReads() { return bulkReads; }

    // ---- chainable configuration ------------------------------------

    /**
     * Where {@link #loop()} reads battery voltage from (e.g.
     * {@code () -> voltageSensor.getVoltage()}). Without a supplier,
     * feed samples through {@link #updateVoltage(double)} instead;
     * {@code loop()} then skips the voltage sample.
     */
    public void setVoltageSupplier(DoubleSupplier voltageSupplier) {
        this.voltageSupplier = voltageSupplier;
    }

    /** Chainable {@link #setVoltageSupplier}. */
    public PowerSystem withVoltageSupplier(DoubleSupplier voltageSupplier) {
        setVoltageSupplier(voltageSupplier);
        return this;
    }

    public DoubleSupplier getVoltageSupplier() { return voltageSupplier; }

    /** Whether brownout state drives the budget derate. Default true. */
    public void setAutoDerate(boolean autoDerate) {
        this.autoDerate = autoDerate;
        if (autoDerate) {
            budget.setDerateFactor(brownout.derateFactor());
        }
    }

    /** Chainable {@link #setAutoDerate}. */
    public PowerSystem withAutoDerate(boolean autoDerate) {
        setAutoDerate(autoDerate);
        return this;
    }

    public boolean isAutoDerate() { return autoDerate; }

    /** Chainable {@link CurrentBudget#setReserveAmps}. */
    public PowerSystem withReserveAmps(double reserveAmps) {
        budget.setReserveAmps(reserveAmps);
        return this;
    }

    /** Chainable {@link LoopProfiler#setLoopBudgetMillis}. */
    public PowerSystem withLoopBudgetMillis(double millis) {
        profiler.setLoopBudgetMillis(millis);
        return this;
    }

    /** Chainable {@link HardwareScheduler#setMaxTasksPerLoop}. */
    public PowerSystem withMaxTasksPerLoop(int maxTasksPerLoop) {
        scheduler.setMaxTasksPerLoop(maxTasksPerLoop);
        return this;
    }

    /** Chainable {@link HardwareScheduler#setTimeBudgetMillis}. */
    public PowerSystem withTimeBudgetMillis(double millis) {
        scheduler.setTimeBudgetMillis(millis);
        return this;
    }

    // ---- registration facade -----------------------------------------
    // Each delegates to the owning part and returns this, so a whole
    // robot wiring is one chained expression. Duplicate names throw,
    // exactly as the parts do.

    /** Registers a current consumer; see {@link CurrentBudget#register}. */
    public PowerSystem consumer(String name, CurrentPriority priority) {
        budget.register(name, priority);
        return this;
    }

    /** Registers a current consumer capped at {@code maxAmps}. */
    public PowerSystem consumer(String name, CurrentPriority priority,
                                double maxAmps) {
        budget.register(name, priority, maxAmps);
        return this;
    }

    /** Registers a current consumer with a cap and a floor. */
    public PowerSystem consumer(String name, CurrentPriority priority,
                                double maxAmps, double minAmps) {
        budget.register(name, priority, maxAmps, minAmps);
        return this;
    }

    /** Registers a consumer with a floor and no cap. */
    public PowerSystem consumerWithFloor(String name,
                                         CurrentPriority priority,
                                         double minAmps) {
        budget.registerWithFloor(name, priority, minAmps);
        return this;
    }

    /** A read task every loop; see {@link HardwareScheduler#read}. */
    public PowerSystem read(String name, Runnable body) {
        scheduler.read(name, body);
        return this;
    }

    /** A read task every {@code periodLoops} loops, phase auto-staggered. */
    public PowerSystem read(String name, int periodLoops, Runnable body) {
        scheduler.read(name, periodLoops, body);
        return this;
    }

    /** A write task every loop; see {@link HardwareScheduler#write}. */
    public PowerSystem write(String name, Runnable body) {
        scheduler.write(name, body);
        return this;
    }

    /** A write task every {@code periodLoops} loops, phase auto-staggered. */
    public PowerSystem write(String name, int periodLoops, Runnable body) {
        scheduler.write(name, periodLoops, body);
        return this;
    }

    /** An {@link TaskKind#OTHER} task every loop. */
    public PowerSystem task(String name, Runnable body) {
        scheduler.task(name, body);
        return this;
    }

    /** Runs {@code body} once, {@code delayLoops} loops from now. */
    public PowerSystem oneShot(String name, int delayLoops, Runnable body) {
        scheduler.oneShot(name, delayLoops, body);
        return this;
    }

    /** Brownout transition listener; see {@link BrownoutDetector#addListener}. */
    public PowerSystem onBrownout(BrownoutListener listener) {
        brownout.addListener(listener);
        return this;
    }

    /** A coalesced motor channel on the default hub. */
    public PowerSystem motor(String name, DoubleConsumer writer) {
        writes.motor(name, writer);
        return this;
    }

    /** A coalesced motor channel on {@code hub}. */
    public PowerSystem motor(String name, String hub,
                             DoubleConsumer writer) {
        writes.motor(name, hub, writer);
        return this;
    }

    /** A coalesced servo channel on the default hub. */
    public PowerSystem servo(String name, DoubleConsumer writer) {
        writes.servo(name, writer);
        return this;
    }

    /** A coalesced servo channel on {@code hub}. */
    public PowerSystem servo(String name, String hub,
                             DoubleConsumer writer) {
        writes.servo(name, hub, writer);
        return this;
    }

    /** A coalesced servo channel with tolerance and refresh cap. */
    public PowerSystem servo(String name, String hub, double tolerance,
                             double maxRefreshHz, DoubleConsumer writer) {
        writes.servo(name, hub, tolerance, maxRefreshHz, writer);
        return this;
    }

    /** A coalesced continuous-rotation servo channel on the default hub. */
    public PowerSystem crServo(String name, DoubleConsumer writer) {
        writes.crServo(name, writer);
        return this;
    }

    /** A coalesced continuous-rotation servo channel on {@code hub}. */
    public PowerSystem crServo(String name, String hub,
                               DoubleConsumer writer) {
        writes.crServo(name, hub, writer);
        return this;
    }

    /** A hub's pre-refresh hook (on the robot: {@code hub::clearBulkCache}). */
    public PowerSystem bulkHub(String hub, Runnable clearAction) {
        bulkReads.registerHub(hub, clearAction);
        return this;
    }

    /** Registers a cached bulk read; keep the handle to read the snapshot. */
    public <T> BulkReadCache.CachedValue<T> bulkRead(
            String hub, String name, Supplier<T> supplier) {
        return bulkReads.register(hub, name, supplier);
    }

    /** Registers a cached bulk read on the default hub. */
    public <T> BulkReadCache.CachedValue<T> bulkRead(
            String name, Supplier<T> supplier) {
        return bulkReads.register(name, supplier);
    }

    // ---- loop facade ---------------------------------------------------

    /**
     * Feeds one voltage sample, applies the derate (if enabled),
     * and returns the brownout state.
     */
    public BrownoutState updateVoltage(double voltage) {
        BrownoutState state = brownout.update(voltage);
        if (autoDerate) {
            budget.setDerateFactor(brownout.derateFactor());
        }
        return state;
    }

    /**
     * The once-per-loop call: loop-period timing, voltage sample +
     * derate (when a supplier is set), and due hardware tasks.
     * Returns what the scheduler ran. Bulk reads and write flushing
     * are not included; see {@link #refreshAndLoop()} /
     * {@link #runLoop(Runnable)}.
     */
    public ScheduleResult loop() {
        profiler.loopStart();
        DoubleSupplier supplier = voltageSupplier;
        if (supplier != null) {
            updateVoltage(supplier.getAsDouble());
        }
        ScheduleResult result = scheduler.runDue();
        profiler.loopEnd();
        return result;
    }

    /**
     * {@link #loop()} with a bulk-read snapshot first, so scheduled
     * reads and your loop body see one consistent snapshot. Pair
     * with {@link #endLoop()} after queueing writes.
     */
    public ScheduleResult refreshAndLoop() {
        bulkReads.refresh();
        return loop();
    }

    /** Flushes queued coalesced writes; the end-of-loop counterpart. */
    public FlushResult endLoop() {
        return writes.flush();
    }

    /**
     * The whole loop template: {@link #refreshAndLoop()}, then
     * {@code body}, then {@link #endLoop()} — the flush happens
     * even if {@code body} throws (the exception still propagates).
     * Returns what the scheduler ran.
     */
    public ScheduleResult runLoop(Runnable body) {
        Objects.requireNonNull(body, "body");
        ScheduleResult result = refreshAndLoop();
        try {
            body.run();
        } finally {
            endLoop();
        }
        return result;
    }

    /** Times {@code body} as a profiler section. */
    public PowerSystem measure(String name, Runnable body) {
        profiler.measure(name, body);
        return this;
    }

    /** Times {@code body} as a profiler section, returning its value. */
    public <T> T measure(String name, Supplier<T> body) {
        return profiler.measure(name, body);
    }

    // ---- budget / write shortcuts for the loop body -------------------

    /** Sets a consumer's demand in amps; chain, then {@link #allocate()}. */
    public PowerSystem request(String name, double amps) {
        budget.request(name, amps);
        return this;
    }

    /** Sets demand from motor power via {@link CurrentBudget#estimateAmps}. */
    public PowerSystem requestPower(String name, double power,
                                    double stallAmps) {
        budget.requestPower(name, power, stallAmps);
        return this;
    }

    /** Shares the effective budget across current requests. */
    public Allocation allocate() {
        return budget.allocate();
    }

    /** Last allocation's power scale for {@code name} (1 if unknown). */
    public double scaleFor(String name) {
        return budget.getLastAllocation().scaleFor(name);
    }

    /** Amps the last allocation granted {@code name} (0 if unknown). */
    public double grantedFor(String name) {
        return budget.getLastAllocation().grantedFor(name);
    }

    /** {@code power} scaled by the last allocation, clamped to [-1, 1]. */
    public double applyToPower(String name, double power) {
        return budget.getLastAllocation().applyToPower(name, power);
    }

    /** Queues a coalesced write; flushed by {@link #endLoop()}. */
    public PowerSystem queue(String name, double value) {
        writes.queue(name, value);
        return this;
    }

    /**
     * Queues {@code wantedPower} scaled by the last allocation —
     * the request → allocate → queue sequence's last step in one
     * call. The channel and consumer usually share a name.
     */
    public PowerSystem queueScaled(String name, double wantedPower) {
        return queue(name, applyToPower(name, wantedPower));
    }

    /** Flushes queued writes now; same as {@link #endLoop()}. */
    public FlushResult flushWrites() {
        return writes.flush();
    }

    // ---- state shortcuts ------------------------------------------------

    /** Last raw voltage sample, NaN before the first. */
    public double batteryVoltage() { return brownout.getVoltage(); }

    /** Current brownout state. */
    public BrownoutState brownoutState() { return brownout.getState(); }

    /** True in {@link BrownoutState#WARNING} or {@code CRITICAL}. */
    public boolean isBrownout() { return brownout.isBrownout(); }

    /** Current budget derate multiplier (1.0 when normal). */
    public double derateFactor() { return brownout.derateFactor(); }

    /** Mean loop rate in Hz; 0 before two loop starts. */
    public double loopHz() { return profiler.getLoopHz(); }

    /** One telemetry line: brownout, budget, loop, scheduler. */
    public String summary() {
        return brownout.summary() + " | " + budget.summary()
                + " | " + profiler.summary()
                + " | " + scheduler.summary()
                + " | " + writes.summary()
                + " | " + bulkReads.summary();
    }

    /**
     * Resets all parts (statistics, requests, schedules).
     * Registrations, caps, tuning, and the voltage supplier stay.
     */
    public void reset() {
        brownout.reset();
        budget.reset();
        if (autoDerate) {
            budget.setDerateFactor(brownout.derateFactor());
        }
        profiler.reset();
        scheduler.reset();
        writes.reset();
        bulkReads.reset();
    }

    /**
     * Wiring builder: every method mirrors a facade method on
     * {@link PowerSystem} (plus the constructor-time tuning a
     * facade cannot change later: clock, brownout config, budget
     * amps). Registrations apply in call order at {@link #build()}.
     * Anything not covered here stays reachable through the parts
     * after building.
     */
    public static final class Builder {
        private Clock clock;
        private BrownoutConfig brownoutConfig = BrownoutConfig.defaults();
        private double budgetAmps = CurrentBudget.DEFAULT_BUDGET_AMPS;
        private final List<Consumer<PowerSystem>> wiring = new ArrayList<>();

        private Builder() { }

        /** Explicit clock (tests: a fake). Default: the shared clock. */
        public Builder clock(Clock clock) {
            this.clock = clock;
            return this;
        }

        /** Battery voltage source sampled by {@link #loop()}. */
        public Builder voltageSupplier(DoubleSupplier voltageSupplier) {
            wiring.add(p -> p.withVoltageSupplier(voltageSupplier));
            return this;
        }

        /** Full brownout tuning; see {@link BrownoutConfig}. */
        public Builder brownoutConfig(BrownoutConfig config) {
            this.brownoutConfig =
                    Objects.requireNonNull(config, "config");
            return this;
        }

        /** Brownout thresholds, other tuning at defaults. */
        public Builder brownout(double warnVoltage,
                                double criticalVoltage) {
            return brownoutConfig(
                    BrownoutConfig.of(warnVoltage, criticalVoltage));
        }

        /** Total current budget in amps. Default 18. */
        public Builder budgetAmps(double budgetAmps) {
            this.budgetAmps = budgetAmps;
            return this;
        }

        /** Amps held back from allocation (hub, servos, sensors). */
        public Builder reserveAmps(double reserveAmps) {
            wiring.add(p -> p.withReserveAmps(reserveAmps));
            return this;
        }

        /** Loop period above this (ms) counts as an overrun. */
        public Builder loopBudgetMillis(double millis) {
            wiring.add(p -> p.withLoopBudgetMillis(millis));
            return this;
        }

        /** Max scheduled tasks run per loop; 0 = no cap. */
        public Builder maxTasksPerLoop(int maxTasksPerLoop) {
            wiring.add(p -> p.withMaxTasksPerLoop(maxTasksPerLoop));
            return this;
        }

        /** Time budget for due tasks per loop (ms); 0 = no budget. */
        public Builder timeBudgetMillis(double millis) {
            wiring.add(p -> p.withTimeBudgetMillis(millis));
            return this;
        }

        /** Whether brownout state drives the budget derate. Default true. */
        public Builder autoDerate(boolean autoDerate) {
            wiring.add(p -> p.withAutoDerate(autoDerate));
            return this;
        }

        public Builder consumer(String name, CurrentPriority priority) {
            wiring.add(p -> p.consumer(name, priority));
            return this;
        }

        public Builder consumer(String name, CurrentPriority priority,
                                double maxAmps) {
            wiring.add(p -> p.consumer(name, priority, maxAmps));
            return this;
        }

        public Builder consumer(String name, CurrentPriority priority,
                                double maxAmps, double minAmps) {
            wiring.add(p -> p.consumer(name, priority, maxAmps, minAmps));
            return this;
        }

        /** A consumer with a floor and no cap. */
        public Builder consumerWithFloor(String name,
                                         CurrentPriority priority,
                                         double minAmps) {
            wiring.add(p -> p.consumerWithFloor(name, priority, minAmps));
            return this;
        }

        /** A read task every loop. */
        public Builder read(String name, Runnable body) {
            wiring.add(p -> p.read(name, body));
            return this;
        }

        /** A read task every {@code periodLoops} loops. */
        public Builder read(String name, int periodLoops, Runnable body) {
            wiring.add(p -> p.read(name, periodLoops, body));
            return this;
        }

        /** A write task every loop. */
        public Builder write(String name, Runnable body) {
            wiring.add(p -> p.write(name, body));
            return this;
        }

        /** A write task every {@code periodLoops} loops. */
        public Builder write(String name, int periodLoops, Runnable body) {
            wiring.add(p -> p.write(name, periodLoops, body));
            return this;
        }

        /** Brownout transition listener. */
        public Builder onBrownout(BrownoutListener listener) {
            wiring.add(p -> p.onBrownout(listener));
            return this;
        }

        public Builder motor(String name, DoubleConsumer writer) {
            wiring.add(p -> p.motor(name, writer));
            return this;
        }

        public Builder motor(String name, String hub,
                             DoubleConsumer writer) {
            wiring.add(p -> p.motor(name, hub, writer));
            return this;
        }

        public Builder servo(String name, DoubleConsumer writer) {
            wiring.add(p -> p.servo(name, writer));
            return this;
        }

        public Builder servo(String name, String hub,
                             DoubleConsumer writer) {
            wiring.add(p -> p.servo(name, hub, writer));
            return this;
        }

        public Builder servo(String name, String hub, double tolerance,
                             double maxRefreshHz, DoubleConsumer writer) {
            wiring.add(p -> p.servo(name, hub, tolerance,
                    maxRefreshHz, writer));
            return this;
        }

        public Builder crServo(String name, DoubleConsumer writer) {
            wiring.add(p -> p.crServo(name, writer));
            return this;
        }

        public Builder crServo(String name, String hub,
                               DoubleConsumer writer) {
            wiring.add(p -> p.crServo(name, hub, writer));
            return this;
        }

        /** Photon parallel-across-hubs switches, per kind. */
        public Builder parallelize(boolean motors, boolean servos) {
            wiring.add(p -> p.writes().parallelize(motors, servos));
            return this;
        }

        /** A hub's pre-refresh hook ({@code hub::clearBulkCache}). */
        public Builder bulkHub(String hub, Runnable clearAction) {
            wiring.add(p -> p.bulkHub(hub, clearAction));
            return this;
        }

        /**
         * A cached bulk read. The handle is not returned here;
         * fetch it after building with
         * {@code power.bulkReads().get(name)}, or register through
         * {@link PowerSystem#bulkRead(String, String, Supplier)}
         * when you want the handle in hand.
         */
        public <T> Builder bulkRead(String hub, String name,
                                    Supplier<T> supplier) {
            wiring.add(p -> p.bulkRead(hub, name, supplier));
            return this;
        }

        /** A cached bulk read on the default hub. */
        public <T> Builder bulkRead(String name, Supplier<T> supplier) {
            wiring.add(p -> p.bulkRead(name, supplier));
            return this;
        }

        public PowerSystem build() {
            PowerSystem system =
                    new PowerSystem(clock, brownoutConfig, budgetAmps);
            for (Consumer<PowerSystem> step : wiring) {
                step.accept(system);
            }
            return system;
        }
    }
}
