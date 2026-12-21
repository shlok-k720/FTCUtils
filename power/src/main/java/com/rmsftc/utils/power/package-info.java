/**
 * Robot power and loop budgeting, pure JVM: brownout detection
 * ({@link com.rmsftc.utils.power.BrownoutDetector}), current
 * budgeting across mechanisms
 * ({@link com.rmsftc.utils.power.CurrentBudget}), a loop-time
 * profiler ({@link com.rmsftc.utils.power.LoopProfiler}), and a
 * hardware scheduler that staggers reads and writes across loops
 * ({@link com.rmsftc.utils.power.HardwareScheduler}), Photon-style
 * write coalescing with cache tolerance, refresh caps, and
 * per-kind parallel-across-hubs flushing
 * ({@link com.rmsftc.utils.power.caching.WriteCoalescer}), and manual
 * bulk-read snapshots ({@link com.rmsftc.utils.power.caching.BulkReadCache}),
 * tied together
 * by {@link com.rmsftc.utils.power.PowerSystem} — a brownout
 * automatically derates the current budget.
 *
 * <p>Nothing here touches FTC hardware types: voltage and current
 * arrive through suppliers or plain numbers, and scheduled work is
 * plain {@link java.lang.Runnable}s, so the same code runs in unit
 * tests, in a desktop simulator, and on the robot. The
 * UtilDashboard pages that display all of this live in the
 * {@code ftc} module
 * ({@code com.rmsftc.utils.ftc.dashboard.pages.PowerPage} and
 * {@code LoopSchedulerPage}), because the dashboard {@code Page}
 * type lives there and {@code ftc} already depends on this module —
 * depending back would be a cycle.
 *
 * <p>Typical loop:
 * <pre>
 * PowerSystem power = PowerSystem.shared();
 * power.setVoltageSupplier(() -&gt; voltage.getVoltage());
 * power.budget().register(CurrentConsumer.of("drive", CurrentPriority.HIGH, 12));
 * power.scheduler().read("encoders", 1, () -&gt; readEncoders());
 * power.scheduler().write("servos", 2, () -&gt; writeServos());
 *
 * // every loop:
 * power.loop();                       // brownout + derate + scheduler + loop timing
 * Allocation a = power.budget().request("drive", driveAmps).allocate();
 * drive.setPower(power * a.scaleFor("drive"));
 * telemetry.addLine(power.summary());
 * </pre>
 */
package com.rmsftc.utils.power;
