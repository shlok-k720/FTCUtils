# UtilDashboard simulator

Runs the real UtilDashboard server on a desktop JVM with mock robot
data, so the web UI can be checked (layout, styling, panels) without a
Control Hub — same idea as the Pedro AutoTune fork's desktop tuner.

```sh
bash tools/dashboard-sim/run.sh          # port 20373
bash tools/dashboard-sim/run.sh 8080     # custom port
```

Then open http://127.0.0.1:20373/ — Home, DriverStation (OpModes,
Telemetry, Graph, Config, Logcat panels), and Log Files, all fed by
mock data: grouped fake OpModes (init/start/stop buttons work against
a mock state machine), live telemetry, config values of every type
(double/int/long/boolean/String/enum/array, explicit + `@DashboardConfig`
scan), graph series, logcat lines at every level, sample log files,
and a wandering battery voltage. Long names/values are included on
purpose to stress the layout.

How it works: `run.sh` compiles the `:logger` Java sources and the
`ftc` dashboard package against the tiny SDK stubs in `stubs/`
(`Telemetry`, `Func`, `OpModeManagerImpl`, `Hooks`) plus
`src/DashboardSim.java`, which injects a fake `OpModeControl` via
`UtilDashboard.opModeControl(...)`. Requires only a JDK (8+; uses
`$JAVA_HOME` when set).

Nothing here ships: `tools/` is not a Gradle module
(`settings.gradle.kts` includes only `:logger`, `:core`, `:ftc`,
`:telemetry`) and no published artifact contains the simulator or its
stubs. Build output lands in `tools/dashboard-sim/build/` (gitignored).
