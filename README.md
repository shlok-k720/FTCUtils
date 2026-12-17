# FTCUtils
FTC Utils — small reusable utilities for FTC robot code (pure JVM `logger`, `core`, and `telemetry` + FTC-facing `ftc`; `core` re-exports `logger` via `api(project(":logger"))`, so logging API is unchanged for core consumers).

## Core (`com.rmsftc.utils`)

- **math**
  - `MathOperand<T>` — add/subtract/multiply/divide/remainder, with Kotlin `+ - * / %` operators.
  - `MathUtils` — clamp, lerp, mapRange, angle wrap + shortest error, deadband, rate limiting, sign-preserving square/cube, epsilon-equals, positive-range normalization ([0, 360) / [0, 2π)), shortest-path angle interpolation, degree/radian conversion, `headingTo(dx, dy)`.
  - `Statistics` — mean, median, min/max, population + sample variance/stddev, percentiles (linear interpolation).
  - `Matrix` — small immutable dense matrix (add/subtract/multiply/transpose/inverse/determinant), written for this library instead of an external dependency. Implements `MathOperand` (divide is right division, remainder is element-wise), so Kotlin `+ - * / %` work on matrices.
  - **units** (`math.units`) — `NumericalValue<U>` (a value tagged with a unit; arithmetic converts operands first) and `NumericalUnit<U>` with *from-base* factors (how many of the unit make one base unit). Built-ins in `math.units.basic`: `AngleUnit` (base radian), `DistanceUnit` (base meter), `TimeUnit` (base second), `NumberUnit`.
  - **geometry** — a mutable, Pedro Pathing-compatible family. `Pose` extends Pedro's `Pose` but keeps its own `x`/`y`/`heading` with setters (`setX`/`setY`/`setHeading`/`set`), overriding every operation to use them (Pedro's pose is immutable, so nothing delegates to `super` for state); `Vector` extends Pedro's `Vector` (mutable via `set`/`setAll` on the shared `elements` array). They *are* Pedro types, so they pass anywhere Pedro expects them. `Vector2D` wraps Pedro's (its constructor is private) with the same API plus `toPedro()`/`fromPedro()` and `setX`/`setY`/`set`. Pedro core is `compileOnly` here — declare it yourself, as you already do.
  - `DriveVector` — mutable drive command (forward/strafe/turn) extending Pedro's `DrivePowers`, with field-centric rotation (including an alliance-aware overload).
- **filter**
  - `Filter` — functional filter `update(newInput, covariance, oldOutput)`; factories for low-pass, high-pass, and moving average; filters combine with the `MathOperand` operations. Default `predict()`, `update(double[])` and `reset()` (no-ops) let stateful filters implement the interface.
  - `FilterState` — stateful wrapper that holds the previous output and covariance; `reset()` also resets the wrapped filter.
  - `KalmanFilter` — linear Kalman filter over a matrix state (F/B/H/Q/R), Joseph-form covariance update. Implements `Filter` (scalar update is a 1-D predict+correct convenience).
  - `ExtendedKalmanFilter` — EKF for nonlinear models: caller supplies the process/measurement functions and their Jacobians. Implements `Filter` the same way.
- **control**
  - `Controller` — functional controller `evaluate(setpoint, input)`; P/I/D/PID/PIDF factories, piecewise composition, `MathOperand` combinators.
  - `PiecewiseController` — switches controllers by |error| threshold.
  - `Limiter` — rate + output limiter driven by a `LimiterConfig`.
  - `LimiterConfig`, `PidConfig` — tunable configs (see below).
- **config**
  - `Configuration<T>` / `IConfiguration<T>` / `Configurator<T>` — config framework: `defaults()` then a configurator lambda overrides.
  - `config.vars` — `Val<T>` (read-only value or live view), `Var<T>` (read/write value or provider alias; named vars carry a `Section`, register in `Variables`, support `Validator`s, mutability locking, and `at()` temporary overrides), `ValGetter`, `ValSetter`, `VarProvider`, `Section`, `Validation`, `Validator`, `Modifier`, `Variables`, `GarbageCollector`, and Kotlin aliases/factories in `config.vars.kt` (`DoubleVar`, `IntVar`, `StrVar`, `BoolVar`).
- **blackboard** — `Blackboard` + `BlackboardCallback`: a shared key-value store (string or enum keys) with change callbacks, for passing state between behavior trees, state machines, and commands. API-compatible with BehaviorArchitectures' `util` Blackboard (see the plan below).
- **logger** — `Logger` (static log-event bus: `log(caption, data)` plus `debug`/`info`/`warn`/`error`, lazy `Supplier` message forms, `LogLevel` + `setMinimumLevel`, `attachLogger`/`attachSink`/`removeLogger`/`reset`, `isEnabled`, broken-sink isolation with `getSinkFailureCount()`) + `LogSystem` (the sink interface; override its level/type-aware forms to route by severity or type) + `LogType` + `FileLogSystem`. API-compatible with BehaviorArchitectures' `util` Logger (minus its caption constants). FTCUtils' own code logs through it: silent degradations (storage parse failures, rejected `Var` sets, failing blackboard callbacks, non-finite limiter/filter inputs, daemon scan/invocation failures) warn or error instead of vanishing. Kotlin forms live in `LoggerExtensions.kt` (typed extensions with trailing-lambda lazy messages: `BAType.CMD1.debug("Scheduler") { "ran $command" }`).

  **LogType filtering (telemetry clutter):** every event carries a `LogType` — untagged calls are `LogType.UTILITY`. Libraries define their own types as an enum implementing `LogType` (e.g. `enum BAType implements LogType { CMD1, CMD2, FSM, TREES, ... }`) and tag their calls (`Logger.debug(BAType.CMD1, caption, data)`). By default only `UTILITY` is enabled, plus WARN/ERROR of any type (problems are never hidden), so verbose module types stay off the driver station until `Logger.enableType(BAType.CMD1)` opts them in (`disableType`, `setEnabledTypes(...)` allowlist, `setDisabledTypes(...)` denylist (everything else enabled), and `enableAllTypes()` also exist; `reset()` restores the defaults). `Logger.setMinimumLevel(type, level)` adds a per-type level floor on top (it cuts even that type's WARN), for silencing one chatty subsystem to errors-only.

  **Session files, rotation, async:** `FileLogSystem` appends timestamped `[LEVEL] [TYPE] caption: data` lines to `/sdcard/FIRST/ftcutils.log` by default. `FileLogSystem.forSession(dir, session, options)` instead writes a per-OpMode file (`2026-12-15_213704_RedAuto.log`) starting with a `LogSession` header (start time, OpMode, versions, battery where supplied). `LogFileOptions` opts into rotation past a size cap, keeping only the newest N files / total bytes (oldest deleted first — a season of session logs cannot fill the hub), and async batched writing through a bounded queue that drops the oldest line when full (`getDroppedCount()`; `flush()`/`close()` drain). No options = the historical synchronous append-forever behavior.

  **Anti-spam:** `Logger.setDedupeEnabled(true)` collapses consecutive identical events into one line plus a `(repeated N more times)` summary. `Logger.logEvery(key, intervalMs, caption, data)` (plus `debugEvery`/`infoEvery`/`warnEvery`/`errorEvery` and lazy/typed forms) caps a call site to one event per interval.

  **Crash capture and ring buffer:** `Logger.enableRingBuffer()` keeps the last ~500 events in memory, captured *before* filtering, so hidden DEBUG survives; `setRingBufferAutoDump(true)` dumps that run-up to the sinks on every ERROR. `CrashCapture.install()` chains an uncaught-exception handler that logs the stack trace plus the ring buffer's last lines, flushes every sink, then delegates to the previous (Android runtime) handler — nothing is swallowed. `Logger.log(type, throwable)` / `error(caption, throwable)` log full stack traces on demand (the `(caption, data, throwable)` forms keep the short summary).

  **Faults:** `Logger.faults()` is a named-fault registry — `raise("shooter-jam", detail)` / `clear("shooter-jam")`, per-fault counts, active/cleared state, transition logging (re-raising while active only counts), and `summary()` as one telemetry line (`Faults: 1 active: shooter-jam x3 (5 raised total)`).

  **Numeric CSV:** `Logger.logValue("shooterRpm", rpm)` feeds `ValueSink`s for graphing, never the text sinks; typed values follow the same enable filtering as DEBUG/INFO. `CsvValueLogSystem` writes long-format `timestamp_ms,name,value` CSV (per-session naming, rotation, and async via the same `LogFileOptions`); `logValueEvery` throttles samples.

  **Log download (default off):** `LogDownloadServer` serves a log directory over HTTP for cable-free downloads in the pit. Supply a port and visit `http://<robot-ip>:<port>/` (optional `?token=`); use port `0` to select a free port, available via `getPort()` after starting. Nothing starts it for you. **Check the current FTC game manual and event rules on wireless communication/external devices before enabling it at a competition** — it is a pit/practice helper, and the safe default at an event is off. No encryption; only files directly inside the directory are served.
- `Enums` — `AllianceColor` (RED/BLUE/UNKNOWN, with `fieldCentricOffset()`), `RobotMode` (AUTONOMOUS/TELEOP/TEST with time limits), `MatchMode` (PLAYOFFS/QUALIFICATIONS).
- `Clock` — any time supplier as `NumericalValue<TimeUnit>` (`Clock.SYSTEM` reads `System.nanoTime()`; `nowNanos()`/`asLongSupplier()` for plain longs; `Clock.Helper` tracks dt per instance). Lives in core so pure-JVM code can take a `Clock` instead of a raw `Supplier<Long>`.

## Telemetry (`com.rmsftc.utils.telemetry`)

Pure JVM telemetry utilities, wired into `ftc` via `api(project(":telemetry"))`.

- `Logger` — the output sink interface (`log(String)`), with `SystemLogger` (stdout), `StringLogger` (collects in memory), and `MultipleLogger` (fan-out).
- **selection** — a question/answer menu system. `Question` + `Choices` + `AnswerChoice` render to text through a `DisplayFormat` (`DisplayFormat.instance` for plain text, `DisplayFormat.HTML` for dashboard HTML); `EnumChoices` builds choices from an enum; `Select` has short factories (`a`/`q`/`c`/`p`). `Prompter` runs a queue of questions: `getString()` renders the current one, `highlight(i)` moves the selection, `select(i)`/`confirm()` answer programmatically and advance, `getAnswers()` collects the picks. The gamepad-driven version lives in `ftc` (`GamepadMenu`).
- **html** — `Html`, a tiny HTML string builder (escape, bold/italic, `<br/>`, `<hr/>`, lists), and `HtmlLogger` (an `AdvancedLogger` that accumulates HTML: plain messages escaped, `logHTML` markup passed through).

## Ftc (`com.rmsftc.utils.ftc`)

FTC-facing code:

- **daemons** — `DaemonManager` (Sinister-scanned `@FTCDaemon` registration; daemon methods must be static, zero-arg, void) and `ClockManager`, the classic daemon usage: one static `Clock` (get/set, defaults to `Clock.SYSTEM`) whose daemon snapshots time and computes `dt` every loop (`getTime()`, `getDt()`, `getDtSeconds()`).
- **utils** — `Storage` (SharedPreferences-backed persistence with typed getters and a generic `Value<T>` format/parse interface — built-ins for String/Int/Long/Double/Float/Boolean, custom implementations for anything else), `Hooks` (event-loop lifecycle wiring for the opmode manager + storage). (`Clock` itself lives in core; `ClockManager` above is the FTC-facing daemon around it.)
- **hardware** — `SmartMotor` (power target + rate limiter, applied in `update(dtSeconds)`) and `MecanumDrive` (four-`SmartMotor` mecanum drive: robot-centric `drive` — including a `drive(DriveVector)` overload — + field-centric `driveFieldCentric`, wheel powers normalized, applied in `update(dtSeconds)`).
- **telemetry** — `TelemetryLogger` (a telemetry-module `AdvancedLogger` backed by an FTC `Telemetry`; pass `FtcDashboard.getInstance().getTelemetry()` for dashboard HTML), `LogSinks` (ready-made core-`Logger` sinks: `LogSinks.telemetry(telemetry)` for the driver station, `LogSinks.logcat()` for Android logcat, `LogSinks.file()` for the Control Hub file log — attach at OpMode init; `LogSinks.sessionFile(hardwareMap, opModeName, dir, options)` for per-OpMode session files with battery voltage, FTC SDK/Android versions, and device filled in from the robot, `sessionValueFile(...)` for the matching CSV, `faultSummary(telemetry)` for the one-line fault summary, and `downloadServer(dir, port)` returning a not-started `LogDownloadServer`), and `GamepadMenu` (dpad to move, `a` to confirm, over a `Prompter`).

## BehaviorArchitectures plan

FTCUtils is intended to eventually replace BehaviorArchitectures' `util` module: BA's modules would depend on FTCUtils (`api(...)`) and BA's `util` would be deleted. The pieces are already in place:

- BA `com.rmsftc.util.blackboard.Blackboard`/`BlackboardCallback` ↔ FTCUtils `com.rmsftc.utils.blackboard.*` — same API.
- BA `com.rmsftc.util.logger.Logger`/`LogSystem` ↔ FTCUtils `com.rmsftc.utils.logger.*` — same mechanism and API; BA's caption constants stay BA-side (they name BA packages).

The later swap is therefore: change the dependency in BA's four modules, rename imports `com.rmsftc.util` → `com.rmsftc.utils`, move the caption constants into BA, delete `util`. No behavior changes expected; BA's util tests should pass against the FTCUtils equivalents.
