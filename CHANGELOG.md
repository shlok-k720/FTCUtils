# Changelog

All notable changes to this project are documented here, in Keep a Changelog format.
The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- `Actuator` interface (power/velocity/position/update/stop) implemented
  by `MotorEx` and the new `ServoEx`. `ServoEx` wraps a standard `Servo`
  (position 0..1/degrees, range, reversed) or a continuous `CRServo`
  (power, closed-loop position via `setPositionSensor`), with limiter +
  write cache and extensible `ServoMode`/`ServoModes`
  (STANDARD/CONTINUOUS/POSITION + custom). Kotlin `toServoEx()`.
- Position control: `MotorMode.POSITION` + core `PositionController`
  (PIDF + kS + gravity `kG`: `GravityMode.CONSTANT` elevator /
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
  (Pedro-Pathing PR #211): `evaluate(error)` for error-only calls,
  `evaluateWithVelocity(setpoint, input, velocity)` (derivative term
  `-kD*velocity`; separate name because the 3-arg `evaluate` here is
  dt), and `Controller.pvs(kP, kV, kS)` returning a
  `VelocityController`. Compositions/piecewise forward velocity.
- `VelocityController` gains the same gravity utility as
  `PositionController` (`kG`, `setGravityConstant`/`setGravityArm`/
  `clearGravity`/`gravityFeedforward`, copied by `copy()`); a
  continuous `ServoEx` with a position sensor now also runs
  closed-loop velocity (`ServoMode.VELOCITY`).

### Changed

- `VelocityConfig` split in two: `MotorConfig` (core `control`) now
  holds only the motor facts `ticksPerRev` and `maxVelocity`
  (shareable between motors, `clampVelocity(...)` helper), and the
  velocity loop is the separate `VelocityController` — a `Controller`
  holding the PIDF gains + SVA feedforward (`kS`/`kV`/`kA`) as live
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
  gains/gravity on them directly. The `Actuator` default
  `setGravityConstant`/`setGravityArm` and the
  `setPositionController`/`setVelocityController` setters are removed;
  direct `setPower(...)` still works and leaves velocity/position mode.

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
