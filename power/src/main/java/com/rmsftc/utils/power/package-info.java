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
 * <p>Typical wiring and loop (the parts stay accessible for
 * anything the facade does not cover):
 * <pre>
 * PowerSystem power = PowerSystem.builder()
 *         .voltageSupplier(() -&gt; voltage.getVoltage())
 *         .consumer("drive", CurrentPriority.HIGH, 12)
 *         .read("encoders", () -&gt; readEncoders())
 *         .write("servos", 2, () -&gt; writeServos())
 *         .motor("drive", drive::setPower)
 *         .build();
 *
 * // every loop: bulk snapshot + brownout/derate + due tasks,
 * // then the body, then queued writes flush
 * power.runLoop(() -&gt; {
 *     power.request("drive", driveAmps).allocate();
 *     power.queueScaled("drive", drivePower);
 * });
 * telemetry.addLine(power.summary());
 * </pre>
 */
package com.rmsftc.utils.power;
