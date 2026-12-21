package com.rmsftc.utils.power;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.power.caching.BulkReadCache;
import com.rmsftc.utils.power.caching.WriteCoalescer;

import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * One object holding the robot's whole power picture: the
 * {@link BrownoutDetector}, the {@link CurrentBudget}, the
 * {@link LoopProfiler}, the {@link HardwareScheduler}, the
 * Photon-style {@link WriteCoalescer}, and the
 * {@link BulkReadCache}, wired
 * together so a brownout automatically derates the current budget.
 *
 * <pre>
 * PowerSystem power = PowerSystem.shared();
 * power.setVoltageSupplier(() -&gt; voltage.getVoltage());
 * power.budget().register(CurrentConsumer.of("drive", CurrentPriority.CRITICAL, 12));
 * power.budget().register(CurrentConsumer.of("shooter", CurrentPriority.HIGH));
 * power.scheduler().read("bulk-read", 1, () -&gt; hub.bulkRead());
 * power.scheduler().write("servos", 2, () -&gt; servos.write());
 * power.profiler().setLoopBudgetMillis(20);
 *
 * // every loop:
 * power.loop();   // sample voltage, derate budget, run due tasks, time the loop
 * Allocation a = power.budget()
 *         .request("drive", driveAmps)
 *         .request("shooter", shooterAmps)
 *         .allocate();
 * drive.setPower(a.applyToPower("drive", drivePower));
 * telemetry.addLine(power.summary());
 * </pre>
 *
 * <p>{@link #loop()} order: profiler loop-start (period timing),
 * voltage sample → brownout state → budget derate, then due
 * hardware tasks. Section timing inside the loop is still yours
 * ({@code power.profiler().measure("vision", ...)}).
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

    /**
     * Where {@link #loop()} reads battery voltage from (e.g.
     * {@code () -> voltageSensor.getVoltage()}). Without a supplier,
     * feed samples through {@link #updateVoltage(double)} instead;
     * {@code loop()} then skips the voltage sample.
     */
    public void setVoltageSupplier(DoubleSupplier voltageSupplier) {
        this.voltageSupplier = voltageSupplier;
    }

    public DoubleSupplier getVoltageSupplier() { return voltageSupplier; }

    /** Whether brownout state drives the budget derate. Default true. */
    public void setAutoDerate(boolean autoDerate) {
        this.autoDerate = autoDerate;
        if (autoDerate) {
            budget.setDerateFactor(brownout.derateFactor());
        }
    }

    public boolean isAutoDerate() { return autoDerate; }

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
     * Returns what the scheduler ran.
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
}
