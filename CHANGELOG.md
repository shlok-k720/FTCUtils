# Changelog

All notable changes to this project are documented here, in Keep a Changelog format.
The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.4.0] - 2026-12-22

### Added

- :power/:health ease-of-use facades, builders, defaults and Kotlin DSL shortcuts (additive).

### Added

- Photon-style write coalescing and bulk-read caching in `:power`
  (researched against PhotonCore / SolversLib `photon`):
  `WriteCoalescer` (`com.rmsftc.utils.power.caching`) queues motor/servo values and flushes once per
  loop — latest-wins coalescing, per-channel cache tolerance
  (exact zero always writes for motors/CR servos, non-finite never
  writes), refresh-rate caps that defer rather than drop, and
  `setParallelizeMotors`/`setParallelizeServos` switches mirroring
  Photon's (disable servos with a REV Servo Hub / Servo Power
  Module) driving `flushParallel(executor)`, which flushes
  different hubs concurrently while same-hub writes stay ordered.
  `FlushResult`/channel stats count suppressed writes and estimate
  bus time saved. `BulkReadCache` snapshots registered sensor
  reads on `refresh()` (manual default, auto-when-stale optional)
  with hub clear hooks; `ftc` `LynxBulkCache.install(...)` sets
  every Lynx hub to `BulkCachingMode.MANUAL` and wires
  `clearBulkCache()` in. `PowerSystem.writes()`/`bulkReads()`,
  Kotlin DSL (`writes { motor(...) servo(...) parallelize(...) }`,
  `bulkReads { ... }`). Deliberately not borrowed: Photon's
  acknowledgement-skipping Lynx writes, which need SDK internals
  and USB hub-to-hub cabling instead of RS485.

- Pose estimation (sensor fusion): core `estimation` package fuses
  continuous odometry (Pinpoint-style) with intermittent absolute
  vision fixes (AprilTag/Limelight), WPILib-style. `PoseEstimator`
  interface + `KalmanPoseEstimator` (diagonal Kalman filter, per-axis
  std devs via `PoseStdDevs`), timestamped history buffer so a delayed
  fix is applied at capture time and odometry is replayed forward,
  innovation gating that rejects outlier fixes (`VisionResult` says
  what happened to each fix), a per-update correction clamp so one fix
  can never jump the pose unboundedly, `setEnabled(false)` pure
  odometry passthrough fallback, and hard resets (`resetPose` /
  `resetToVision`) that bypass gate and clamp. `VisionMeasurement`
  carries pose + capture timestamp + optional per-fix std devs +
  typed `VisionSource`; NaN axis = not measured. Stats
  (`PoseEstimatorStats`) count outcomes and expose the last
  innovation/gate distance for tuning. Kotlin DSL
  (`kalmanPoseEstimator(initial) { ... }`, `estimator += measurement`,
  `estimator.estimatedPose`). All poses share one field frame (Pedro
  inches from the corner, heading radians CCW from +x; heading
  differences wrap to [-pi, pi)).
- `ftc` `FusedLocalizer`: a Pedro Pathing `Localizer` wrapping any
  odometry localizer (Pinpoint, dead wheels) and reporting the fused
  pose, so the follower drives on it with no other changes;
  `setFusionEnabled(false)` is the passthrough fallback, `setPose` a
  hard reset of both. Kotlin `localizer.fused { ... }`. Pedro stays
  `compileOnly` in both modules, as with the geometry family.
- SysId characterization (`com.rmsftc.utils.control.sysid`): measure a
  mechanism's feedforward gains instead of guessing them.
  `SysIdRunner` runs quasistatic (slow power ramp) and dynamic (power
  step) tests in both directions over any `SysIdMechanism` (ftc:
  `ActuatorSysIdMechanism` adapts an `Actuator`, filling position
  bounds from its limits), logging power, voltage, position, and
  velocity per sample. `SysIdAnalyzer` fits
  `power = kS*sign(velocity) + kV*velocity + kA*acceleration` (plus an
  optional constant/cosine gravity term kG) by linear regression and
  returns a `SysIdResult` with R-squared/RMSE, typed warnings, and
  `applyTo(...)` for `VelocityController` / `PositionController` /
  `ProfiledPositionController`, plus paste-ready Java/Kotlin
  constants. Gains are in power units (what the controllers output);
  volt versions are available at the nominal voltage. Safety is
  mandatory: position bounds are required unless explicitly waived
  for free-spinning mechanisms, and every tick enforces timeouts,
  power/voltage caps, position bounds, a velocity cap, hard-stop
  stall detection, a loop-stall watchdog, and sensor sanity, cutting
  power immediately on any violation; `abort()` does the same on
  demand. `SimulatedMotor` is a known-gains simulated plant for
  practice and tests. CSV export/import of logged data included.
- UtilDashboard `SysIdPage`: run tests, abort, fit, and copy Java or
  Kotlin constants from the browser (one or several named
  mechanisms). The OpMode loop must still tick `runner.update(dt)`;
  the page warns when no loop is ticking.
- Motion profiling (`com.rmsftc.utils.control.profile`):
  `TrapezoidProfile` and jerk-limited `SCurveProfile` behind the
  `MotionProfile` interface, with unit-typed `ProfileConstraints`
  (max velocity/acceleration/jerk, converted into the position
  unit's family) and `ProfileState` setpoints. Moving starts are
  planned correctly: toward the goal, away from it (brake, then go),
  too fast to stop (overshoot, stop, return), and non-zero goal
  velocity hand-offs. `ProfiledPositionController` (core) tracks a
  profile with PID + kS/kV/kA feedforward — the gains SysId
  measures — and ftc `ProfiledActuatorController` drives an
  `Actuator` with it, clamping goals to the actuator's limits.
- Typed `AccelerationUnit` and `JerkUnit` (ticks/sec^2, RPM/sec,
  ticks/sec^3, ...), with `VelocityUnit.perSecond()` /
  `AccelerationUnit.perSecond()` chaining the unit family and
  Kotlin DSLs/extensions for SysId config, constraints, profiles,
  and actuator adapters.
- Shooter ballistics (`com.rmsftc.utils.ballistics`): vacuum
  projectile solver (`ShooterSolver` / `ProjectileShooterSolver`)
  for fixed-angle shooters (solve velocity from distance) and
  adjustable hoods (solve low/high-arc angle from velocity), with
  launch/target heights, launch-point offset and shooter heading
  offset, mechanism velocity/angle bounds (out-of-bounds and
  physically unreachable shots return infeasible with a typed
  `InfeasibilityReason`, never clamped), and calibration
  velocity-scale/angle-offset separating physics exit velocity
  from commanded velocity. Pose solves apply moving-robot lead
  (virtual-target iteration over time of flight, including
  rotation swing at the launch offset) and optional moving-target
  lead, returning distance, velocity, angle, heading, time of
  flight, apex, entry angle, aim point, and lead offset; typed
  `DistanceUnit`/`AngleUnit`/`TimeUnit` overloads and accessors
  where the unit family fits (linear velocity stays plainly-named
  inches/sec — `VelocityUnit` is rotational). Shadow mode
  (`ShadowShooter`): compares the solver against the current
  command (`CurrentShot`) every loop, logs the delta (throttled
  MATCH/DIFF line plus numeric `logValue` series) and accumulates
  `ShadowStats`, and drives nothing — no actuator type in the API
  and `passThrough` returns the current command unchanged. Kotlin
  DSL (`shadowShooter { config { ... } }`, `64.0.degrees`,
  `8.0.feet`) and Java/Kotlin examples included.
- New `:health` module (`com.rmsftc.utils.health`, pure JVM, depends
  on `:core` + `:logger`; `:ftc` re-exports it): robot health as
  suppliers, never FTC hardware types. `Preflight` runs the
  pre-match checklist (`HealthChecks` one-liners: battery voltage,
  boolean, thresholds, range, presence; optional checks warn instead
  of benching; throwing/null checks fail by name without hiding the
  rest; `NaN` readings fail; disabled checks skip) and reports
  `PreflightReport.isReady()`/`summary()`. `HealthFaultRegistry` is
  the typed fault registry (severity/source/description definitions,
  raise/clear/acknowledge, counts, active duration, listeners,
  bounded history) mirroring into `Logger.faults()` by default so
  existing fault telemetry is unchanged. `MonitorRegistry` ticks
  continuous monitors in the loop (thresholds, battery/current,
  stale-stream freshness, `LoopMonitor` loop-time average/max/p95,
  `StallMonitor` jam detection) and raises/clears `monitor:<name>`
  faults on transitions; preflight failures likewise raise
  `preflight:<name>` faults. `HealthSystem` (plus `shared()`) ties
  the three together with an overall status, readiness, and
  telemetry lines; Kotlin DSL `healthSystem { preflight { ... }
  monitors { ... } }` and Java/Kotlin examples included.
- UtilDashboard `HealthPage` (in `:ftc`, since the dashboard `Page`
  type lives there): overall status/readiness, last preflight
  report, active faults with acknowledge, and live monitor
  readings, with a Run-preflight button. Shows
  `HealthSystem.shared()` by default. No clear-faults button by
  design — faults clear when the condition resolves.
- New `:power` module (`com.rmsftc.utils.power`, pure JVM, depends
  on `:core` + `:logger`; `:ftc` re-exports it): robot power and
  loop budgeting as suppliers/Runnables, never FTC hardware types.
  `BrownoutDetector` watches battery voltage (smoothing,
  confirmation samples, recovery hysteresis, stepwise recovery,
  invalid-sample rejection) and reports NORMAL/WARNING/CRITICAL
  with per-state derate factors, min/mean voltage, sag rate, time
  in state, listeners, and bounded history. `CurrentBudget`
  shares a fixed amp budget across registered consumers by
  priority tier (CRITICAL first, SHEDDABLE cut first; floors
  before proportional sharing, per-consumer caps, reserve +
  derate shrink the effective budget) and returns an immutable
  `Allocation` with `scaleFor`/`applyToPower` per mechanism.
  `LoopProfiler` times named loop sections (`measure`/`scope`/
  `begin`-`end`, nestable) and whole-loop period (Hz, mean/p95/
  max, overruns vs a loop budget) with percentile windows.
  `HardwareScheduler` staggers hardware reads/writes across loops
  (period + auto-staggered phase, reads before writes at equal
  priority, max-tasks-per-loop and time-budget caps with deferral
  instead of spikes, one-shot delayed tasks, failure isolation,
  per-task run/deferred/failure/duration stats). `PowerSystem`
  (plus `shared()`) ties the four together — `loop()` samples
  voltage, derates the budget on brownout, runs due tasks, and
  times the loop; Kotlin DSL `powerSystem { voltage { ... }
  brownout { ... } budget { ... } scheduler { ... } }` and
  Java/Kotlin examples included.
- UtilDashboard `PowerPage` and `LoopSchedulerPage` (in `:ftc`,
  since the dashboard `Page` type lives there): brownout state/
  history, current-budget allocation, and profiler sections on
  Power; loop timing plus per-task schedule/run/deferral stats
  with enable/disable for pit diagnosis on Loop Scheduler. Both
  show `PowerSystem.shared()` by default. Thresholds, budgets,
  periods, and caps stay robot-code decisions — the pages display
  them and reset statistics only.
- Variables persistence, provenance, and match lock (core
  `config.vars`): named `Var`s now persist through a swappable
  `VarStorage` — `FileVarStorage` on the robot (human-readable,
  atomic temp-file-then-rename saves, API-24-safe `java.io`),
  `InMemoryVarStorage` in ftcsim/tests (seed it, run, read back what
  was saved), or any custom implementation; swapping is the one
  `Variables.setStorage(...)` line. `Variables.save()`/`load()`
  (plus opt-in auto-save after every change) move a `VarSnapshot` of
  encoded values plus provenance history; restores are
  all-or-nothing (decode + validate everything before touching any
  var), skip unknown/immutable names with a `VarLoadResult` report,
  coerce numeric types, and support custom types via
  `VarValueCodec` registration (Double/Float/Int/Long/Boolean/
  String/enums built in). Every change records provenance —
  who/when/old/new/`VarChangeSource` — in `Var.getHistory()`
  (capped, default 100), attributed per set
  (`set(value, actor, source)`), per callback
  (`Variables.runWithProvenance`), or automatically for `Modifier`
  apply/revert, persistence loads, and provider delegation; plain
  `set` is `unknown`/`CODE`, and same-value or rejected sets record
  nothing. `Variables.lockForMatch(actor, reason)` (or the
  `acquireMatchLock` scope) blocks every `Var.set` — named or
  unnamed, direct or through a modifier — with `MatchLockException`
  until `unlockAfterMatch`, so tuning cannot change under a running
  match; saving stays allowed, loading is blocked, and a blocked
  garbage collection leaves the var intact. Kotlin extensions
  (`changeHistory`, `lastChange`, `setFromDashboard`,
  `setInSimulation`, `withProvenance`, `withMatchLock`,
  `inMemoryVarStorage`/`fileVarStorage`, `saveVariables`/
  `loadVariables`) and Java/Kotlin examples included.

## [0.3.1] - 2026-12-21

### Added

- Core `Clock.instance` (Java: `Clock.getInstance()` /
  `Clock.setInstance(...)`): the shared clock. `Clock.SYSTEM` is
  removed (breaking) — read `Clock.instance` everywhere so swapping
  in a fake clock takes effect; `Clock.system()` makes a fresh
  system clock. Core `Clock` is now a Kotlin `fun interface`.

## [0.3.0] - 2026-12-21

### Added

- Compound units: `NumericalUnit.divide/multiply` and
  `NumericalValue.dividedBy/times` give `CompoundUnit` values
  (angle/time = velocity, velocity*time = angle, rev/min, ...);
  Kotlin `/` and `*` operators. `AngleUnit.REVOLUTION` added.
  Typed forms: `PositionUnit.per(TimeUnit)` -> `VelocityUnit`,
  `VelocityUnit.times(TimeUnit)` -> `PositionUnit`.

- `Actuator` interface (power/velocity/position/update/stop) implemented
  by `MotorEx` and the new `ServoEx`. `ServoEx` wraps a standard `Servo`
  (position 0..1/degrees, range, reversed) or a continuous `CRServo`
  (power, closed-loop position via `setPositionSensor`), with limiter +
  write cache and extensible `ServoMode`/`ServoModes`
  (STANDARD/CONTINUOUS/POSITION + custom). Kotlin `toServoEx()`.
- Position control: `MotorMode.POSITION` + core `PositionController`
  (PID + kS + gravity `kG`: `GravityMode.CONSTANT` elevator /
  `COSINE` arm `kG*cos(angle)`, via `setGravityConstant`/`setGravityArm`
  on the controller), `setPosition(ticks)`/`setPositionRevolutions`,
  `setPositionLimits`, `atTarget(tolerance)` on motors and servos.
  `MotorEx.getPosition()` now returns `double` ticks
  (`getCurrentPosition()` stays `int`); `resetEncoder()` added.
- `MecanumDrive` holds `Actuator` wheels; beef-up: wheel accessors,
  deadband + input shaping, velocity mode, heading-supplier
  field-centric, direction/zero-power/encoder-reset fan-out, encoder
  odometry (`getOdometryPose`), current draw.
- `SwerveDrive` + `SwerveModule`: drive+steer actuators, kinematics,
  field-centric, optimization, X-lock, velocity mode, deadband/shaping.
- Own `Direction` (`FORWARD`/`REVERSE`, `sign()`/`opposite()`,
  `toMotor()`/`toServo()` + `fromMotor`/`fromServo`) used by
  `Actuator.setDirection`, `MotorEx`, `ServoEx` (replacing
  `setReversed`), and `MecanumDrive.setDirections`.
- `Controller` matches Pedro Pathing's simplified Controller
  (Pedro-Pathing PR #211): `evaluate(error)` for error-only calls
  (feedforward contributes `kS*sign(error)` only — no target for a
  `kV` term), `evaluateWithVelocity(target, error, velocity)` —
  Pedro's argument order, second arg is the error, not the measured
  input (derivative term `-kD*velocity`; separate name because the
  3-arg `evaluate` here is dt) — and `Controller.pvs(kP, kV, kS)`
  (`kP*error + kV*target + kS*sign(target)`) returning a
  `VelocityController`. Compositions/piecewise forward all forms.
- Typed actuator units: core `PositionUnit`/`VelocityUnit`
  (`NumericalUnit`s — ticks/degrees/radians/revolutions/servo 0..1
  fraction; RPM/ticks-per-sec/rad-per-sec/power) with
  `Actuator.setPosition(NumericalValue)` / `setVelocity(...)` /
  `getPositionValue()` / `atTarget(NumericalValue)` / typed limits
  converting into each actuator's own units
  (`getPositionUnit()`/`getVelocityUnit()`). Meaningless conversions
  throw: RPM into a sensorless continuous servo (power only), degrees
  into a motor with unknown ticks-per-rev, velocity/power on a
  standard servo. `ServoEx.setPositionSensor(sensor, unit)` declares
  sensor units.
- A continuous `ServoEx` with a position sensor now also runs
  closed-loop velocity (`ServoMode.VELOCITY`). Gravity (`kG`) lives
  on `PositionController` only, not `VelocityController`.

### Changed

- `VelocityConfig` split in two: `MotorConfig` (core `control`) now
  holds only the motor facts `ticksPerRev` and `maxVelocity`
  (shareable between motors, `clampVelocity(...)` helper), and the
  velocity loop is the separate `VelocityController` — a `Controller`
  holding the PID gains + SVA feedforward (`kS`/`kV`/`kA`) as live
  `Var`s, one per motor (`copy()` for the same gains with fresh state).
  `MotorEx` constructors take `MotorConfig` and/or `VelocityController`
  (both optional); `getVelocityConfig()`/`setVelocityConfig(...)` are
  replaced by `getMotorConfig()`/`setMotorConfig(...)` (controller
  untouched) plus the existing `getVelocityController()`.
  Kotlin `toMotorEx(config, motorConfig,
  velocityController)`. `VelocityConfig` is removed.
- Each actuator owns its two controllers, typed:
  `getPositionController()` returns its `PositionController` and
  `getVelocityController()` its `VelocityController` — configure
  gains on them directly (gravity on the position one). The `Actuator` default
  `setGravityConstant`/`setGravityArm` and the
  `setPositionController`/`setVelocityController` setters are removed;
  direct `setPower(...)` still works and leaves velocity/position mode.
- No duplicate constant terms: `PositionController.f` and
  `VelocityController.f` (and their `pidf()`, now `pid()`) are
  removed — constant power is `kS` (direction-dependent) or, on
  `PositionController`, gravity `kG` (`setGravityConstant`).
  `VelocityController` has no `kG` either; gravity lives on
  `PositionController` only.
- `MotorConfig` shareable vs controllers not, enforced: an actuator
  claims its position/velocity controllers
  (`claimOwnership`/`isClaimed`); handing a claimed controller to a
  second actuator throws `IllegalStateException` — `copy()` for the
  same gains. `MotorConfig` (stateless facts) stays shareable and
  gains `copy()`.
- `getTargetPosition()` returns the limit-clamped target on
  `MotorEx`/`ServoEx`, and `atTarget`/`getPositionError` measure
  against it, so an out-of-range request can still be reached.

### Fixed

- Standard-servo closed-loop POSITION no longer adds sensor units to
  controller output: the output is a correction in servo-fraction
  units added to the commanded fraction, and the hardware write is
  always clamped 0..1 (position limits are sensor units there).
  `getPositionDegrees` reads the hardware fraction;
  `setPositionDegrees`/`getPositionDegrees` throw on continuous
  servos; standard `setRange` validates a 0..1 fraction.
- `ServoEx.stop()`/`stopNow()` on a standard servo now match
  `MotorEx`: leave POSITION, hold the current fraction
  (`stopNow` re-writes it immediately, never snaps to zero), zero
  power/velocity targets, reset controllers/limiter. `MotorEx`
  `stopNow`/`reset` also record the current position as target.
- Standard-servo `setVelocity` contradiction resolved: it throws
  `UnsupportedOperationException` like `setPower` (docs previously
  claimed open-loop power in places); the target is not stored.

## [0.2.1] - 2026-12-18

### Fixed

- JitPack build: `:ftc` (and `:test-utils`) now pass
  `-Xskip-metadata-version-check` to the Kotlin compiler. FTC SDK
  12.0.0 and Sloth/Sinister carry Kotlin 2.4 metadata, which the
  project's Kotlin 2.1.20 compiler cannot read; once `:ftc` gained
  Kotlin sources in 0.2.0, `compileDebugKotlin` crashed and no
  artifacts (including `:logger`) were published for v0.2.0.
  Use v0.2.1; v0.2.0 never resolved on JitPack.

## [0.2.0] - 2026-12-18

Logging you can leave on in a match, a web dashboard, motor velocity
control, and a test-utils module. Several renames are breaking — see
Changed/Removed.

### Added

- `:logger` module: logging moved out of `core` into its own module
  (`com.rmsftc.utils.logger`, same package and API names). `core`
  re-exports it (`api(project(":logger"))`), so existing core users
  change nothing; depend on `:logger` alone if logging is all you want.
- Typed, quiet-by-default logging: every event carries a `LogType`
  (untagged calls are `LogType.UTILITY`; libraries define their own
  types as an enum implementing `LogType`) and a `LogLevel`
  (DEBUG/INFO/WARN/ERROR). By default only UTILITY plus WARN/ERROR of
  any type reach the sinks — opt types in with `Logger.enableType(...)`,
  `setEnabledTypes(...)` (allowlist), `setDisabledTypes(...)`
  (everything except these), or `enableAllTypes()`; per-type level
  floors with `setMinimumLevel(type, level)`. Lazy `Supplier` messages
  cost nothing when filtered out; `logEvery(key, intervalMs, ...)`
  throttles a call site and identical repeats collapse into a
  `(repeated N more times)` summary.
- Log sinks: telemetry, logcat, and file in any combination, with
  broken sinks isolated. Custom sinks in three shapes — plain,
  level-aware, and type+level-aware. `FileLogSystem.forSession(...)`
  writes per-OpMode session files with a header (time, OpMode,
  versions, battery), rotation/size cap, and async writes that never
  stall the loop. `Logger.logValue("shooter/rpm", 3200)` feeds
  timestamped CSV value files for graphing after a match.
- Fault registry: `Logger.faults()` tracks named faults with counts
  and active/cleared state, readable as one telemetry line
  (`Faults: LIMELIGHT_DISCONNECTED x3`).
- Ring buffer + crash capture: the last ~500 events (including
  filtered-out DEBUG) are kept in memory and can dump to the sinks on
  ERROR; `CrashCapture.install()` logs the stack trace plus ring
  buffer, flushes, then chains to the previous handler.
- UtilDashboard (`com.rmsftc.utils.ftc.dashboard`): a dependency-free
  web dashboard (HTTP + WebSocket, port 20373 by default, opt-in via
  `start()`, no authentication — trusted robot network / pit use
  only). Default pages Home, DriverStation, and Log Files; the
  DriverStation page groups OpModes (FTC Dashboard style dropdown
  with separate Init/Start/Stop, Start only after Init), Config,
  Graph, Telemetry, real Android Logcat, and Gamepads (live view plus
  opt-in browser control — complete takeover while live, auto-release
  on silence/stop) as draggable/resizable masonry panels. Custom
  `Page`s and generic page groups (Sequential/Panel/Grid/Tab/Split/
  Accordion), config variables (explicit registration or
  `@DashboardConfig` fields), graphing, an in-browser log viewer
  (search, level/type filters, follow-tail) with download/delete, and
  opt-in camera sample pages (`LimelightPage` MJPEG proxy,
  `OpenCvCameraPage` pushed JPEG frames). A desktop simulator
  (`bash tools/dashboard-sim/run.sh`) runs the real server off-robot;
  it is not part of any published artifact. Log-file download now
  lives in the dashboard's Log Files page (the standalone
  `LogDownloadServer` is gone).
- `MotorEx` + core `PowerCache`: a `DcMotorEx` wrapper with its own
  `Limiter` and write cache (epsilon 0.01 by default; exact zero
  always writes, non-finite never writes). `update(dt)` returns
  whether it wrote; `getPower()` is what the wrapped motor reports,
  `getTargetPower()` the target, `getAppliedPower()` the last written
  power; `flush`/`stop` (ramped)/`stopNow`/`reset`. One limiter+cache
  per motor — share the `LimiterConfig`. Kotlin `motor.toMotorEx(config)`.
  `MecanumDrive` is built on `MotorEx` (raw-motor convenience
  constructors included) with `stopNow()` fan-out.
- MotorEx velocity control: `setVelocity(ticksPerSecond)` /
  `setVelocityRpm(rpm)` run a closed loop on encoder velocity using
  the core `Controller` abstraction — PIDF + SVA feedforward
  (`kS`/`kV`/`kA`) from a core `VelocityConfig` (live `Var`s,
  `ticksPerRev`, `maxVelocity` clamp), or any `Controller` via
  `setVelocityController(...)`. Output still goes through the motor's
  limiter + power cache. Encoder reads: `getPosition()`,
  `getVelocity()` (ticks/sec), `getVelocityRpm()`. Kotlin
  `toMotorEx(config, velocityConfig)`.
- Extensible motor modes: built-in `POWER`/`VELOCITY` plus custom
  `MotorMode`s registered globally (`MotorModes.register`) or per
  motor (`registerMode`, shadows global), selected with `setMode(...)`,
  with `onEnter`/`onExit` hooks; custom output is still
  limiter+cache-bound. `setPower`/`setVelocity` leave custom modes
  cleanly; entering VELOCITY resets the controller.
- Core `Controller` is dt-aware: `evaluate(setpoint, input, dtSeconds)`
  (integral/derivative/feedforward-acceleration use the passed dt, not
  the wall clock; the two-arg form is unchanged), new
  `Controller.feedforward(kS, kV, kA)`, and compositions forward dt
  and `reset()` to every part.
- `:test-utils` module (`com.rmsftc.utils.test[.hardware]`): fake FTC
  hardware for desktop-JVM unit tests — `FakeHardwareMap`,
  `FakeDcMotorEx`/controller with write/call histories, servo, IMU,
  color/distance/analog/digital/voltage fakes — plus `FakeClock` and
  `AndroidLogScope`. **Depend on it with `testImplementation` only**,
  never `implementation`/`api`.

### Changed

- Telemetry rename (breaking): the telemetry display interface
  `Logger` is now `TelemetryLogger`, with its family renamed to match
  (`Multiple`/`String`/`System`/`Advanced`/`Html` + `TelemetryLogger`
  suffix; the ftc module's class is `FtcTelemetryLogger`).
  `com.rmsftc.utils.logger.Logger` (the log system) is unchanged —
  `TelemetryLogger` shows lines on a screen, `Logger` records what
  happened.
- Daemon redesign (breaking): `@FTCDaemon` classpath scanning is
  removed (the scanner only warns). Register explicitly with
  `Daemons.register(...)`, then `Daemons.start()` (5 ms fixed-rate,
  missed slots skipped) on a single background thread; identity
  dedup, priority order, a daemon failing 5 consecutive ticks is
  disabled for the session, generation-guarded start/stop,
  `startSession()` as an `AutoCloseable`, force-stop on OpMode
  PostStop and app Destroy. Bookkeeping only — never hardware — and
  `opModeIsActive()` is never touched. The exemplar `Clock`
  (`Clock.getInstance()`/`setInstance(...)`, Kotlin `Clock.instance`)
  ticks first exactly once; its `dtSeconds()` is the daemon tick
  interval, **not** OpMode loop dt.
- Quiet logging defaults (behavior change): code that relied on
  everything reaching telemetry must now opt its types in. WARN/ERROR
  always pass the type filter. FTCUtils' own internal code now logs
  (storage parse failures, daemon failures, …) under UTILITY, mostly
  at WARN.

### Deprecated

- `SmartMotor` — deprecated `MotorEx` subclass, kept one release.
- `ClockManager`, `DaemonManager`, and `@FTCDaemon` — deprecated
  shims, kept one release; manual `DaemonManager.execute()` iteration
  is a guarded no-op.
