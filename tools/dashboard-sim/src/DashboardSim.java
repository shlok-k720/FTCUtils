import com.rmsftc.utils.ftc.dashboard.DashboardConfig;
import com.rmsftc.utils.ftc.dashboard.OpModeControl;
import com.rmsftc.utils.ftc.dashboard.UtilDashboard;
import com.rmsftc.utils.logger.Logger;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Desktop simulator for UtilDashboard: starts the real dashboard server
 * with mock robot data (fake OpModes, live telemetry, config of every
 * type, graph series, logcat lines, log files, battery) so the web UI
 * can be eyeballed / screenshot-tested without a robot.
 *
 * <p>Run via {@code tools/dashboard-sim/run.sh [port]} (default 20373),
 * then open {@code http://127.0.0.1:20373/}. Init/start/stop buttons
 * drive the mock OpMode state machine; config edits write back into
 * the fields below and are printed to stdout.
 */
public final class DashboardSim {

    enum Alliance { RED, BLUE }

    enum ParkSide { UPPER, LOWER, NONE }

    // Annotated statics, registered via config().scan(...) — the
    // FTC Dashboard @Config-style path.
    @DashboardConfig(group = "Shooter", min = 0, max = 6000)
    public static volatile double targetRpm = 3200;

    @DashboardConfig(group = "Shooter", min = 0, max = 1)
    public static volatile double hoodAngle = 0.64;

    @DashboardConfig(group = "Drive")
    public static volatile boolean fieldCentric = true;

    // Explicit-registration backing fields.
    static volatile int intakePower = 85;
    static volatile long loopCount = 123456L;
    static volatile String robotName = "Chimera";
    static volatile Alliance alliance = Alliance.BLUE;
    static volatile ParkSide parkSide = ParkSide.UPPER;
    static volatile double[] pidGains = {0.012, 0.0, 0.0004};

    /** Fake OpMode list/state machine: stopped -> init -> running. */
    static final class MockOpModes implements OpModeControl {
        private final List<OpModeInfo> infos = Arrays.asList(
                new OpModeInfo("Garden Solo", "Auto", "autonomous",
                        "Scores preload + 3 pollen, parks upper"),
                new OpModeInfo("Garden Partner", "Auto", "autonomous", ""),
                new OpModeInfo("Loading Eight", "Auto", "autonomous",
                        "Long name stress: Loading Eight With Extra Cycles And A Very Long Description That Should Wrap Or Truncate Cleanly"),
                new OpModeInfo("Hive Rush", "Auto", "autonomous", ""),
                new OpModeInfo("Main TeleOp", "TeleOp", "teleop",
                        "Driver + operator, shoot-on-the-move"),
                new OpModeInfo("Solo TeleOp", "TeleOp", "teleop", ""),
                new OpModeInfo("Shooter Characterization", "Tuning", "utility",
                        "Voltage sweep for kS/kV/kA"),
                new OpModeInfo("SOTM Tuning", "Tuning", "utility", ""),
                new OpModeInfo("Vision Test", "Tuning", "utility",
                        "Limelight pipeline + ArduCam AprilTag check"),
                new OpModeInfo("Pinpoint Calibration With A Deliberately Long Name", "Tuning", "utility", ""));
        private String active;
        private String state = "stopped";

        @Override
        public synchronized List<String> opModeNames() {
            List<String> names = new ArrayList<String>();
            for (OpModeInfo info : infos) names.add(info.name);
            return names;
        }

        @Override
        public synchronized List<OpModeInfo> opModeInfos() {
            return infos;
        }

        @Override
        public synchronized String activeName() {
            return active;
        }

        @Override
        public synchronized String state() {
            return state;
        }

        @Override
        public synchronized boolean init(String name) {
            for (OpModeInfo info : infos) {
                if (info.name.equals(name)) {
                    active = name;
                    state = "init";
                    System.out.println("[sim] init " + name);
                    return true;
                }
            }
            return false;
        }

        @Override
        public synchronized boolean start() {
            if (!"init".equals(state)) return false;
            state = "running";
            System.out.println("[sim] start " + active);
            return true;
        }

        @Override
        public synchronized boolean stop() {
            active = null;
            state = "stopped";
            System.out.println("[sim] stop");
            return true;
        }
    }

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 20373;
        File logDir = makeLogFiles();

        MockOpModes opModes = new MockOpModes();
        opModes.init("Main TeleOp");
        opModes.start();

        UtilDashboard dashboard = UtilDashboard.create()
                .port(port)
                .title("Chimera")
                .subtitle("20373 · BIOBUZZ")
                .accentColor("#ff7a1a")
                .logDirectory(logDir)
                .opModeControl(opModes)
                .batteryVoltage(() -> 13.4 + 0.5 * Math.sin(
                        System.currentTimeMillis() / 20000.0))
                .addDefaultPages();

        dashboard.config().scan(DashboardSim.class);
        dashboard.config()
                .registerInt("Intake", "powerPercent",
                        () -> intakePower, v -> {
                            intakePower = v;
                            System.out.println("[sim] intakePower=" + v);
                        }, 0, 100)
                .register("Drive", "loopCount",
                        () -> loopCount, v -> loopCount = ((Number) v).longValue(),
                        long.class)
                .registerString("Robot", "name",
                        () -> robotName, v -> robotName = v)
                .registerEnum("Match", "alliance",
                        () -> alliance, v -> alliance = v, Alliance.class)
                .registerEnum("Match", "parkSide",
                        () -> parkSide, v -> parkSide = v, ParkSide.class)
                .register("Shooter", "pidGains",
                        () -> pidGains.clone(),
                        v -> pidGains = (double[]) v, double[].class)
                .registerDouble("A Very Long Group Name For Layout Stress",
                        "anExtremelyLongConfigValueNameThatMightOverflow",
                        () -> 1234.5678, v -> { }, 0, 10000);

        dashboard.start();
        System.out.println("[sim] UtilDashboard at http://127.0.0.1:"
                + dashboard.getPort() + "/  (Ctrl+C to stop)");

        seedLogcat();
        long startMs = System.currentTimeMillis();
        int tick = 0;
        while (true) {
            tick++;
            double t = (System.currentTimeMillis() - startMs) / 1000.0;
            double rpm = targetRpm + 180 * Math.sin(t * 0.9)
                    + 40 * Math.sin(t * 3.7);
            double heading = (t * 12) % 360;
            dashboard.telemetry()
                    .addData("State", "SHOOTING")
                    .addData("Shooter RPM", Math.round(rpm))
                    .addData("Target RPM", Math.round(targetRpm))
                    .addData("Heading (deg)", String.format("%.1f", heading))
                    .addData("Pose X (in)", String.format("%.2f", 70.75 + 24 * Math.sin(t * 0.3)))
                    .addData("Pose Y (in)", String.format("%.2f", 70.75 + 24 * Math.cos(t * 0.3)))
                    .addData("Pollen held", 2)
                    .addData("Loop time (ms)", String.format("%.2f", 6.5 + Math.abs(Math.sin(t * 2))))
                    .addData("A very long telemetry caption that stresses the layout",
                            "a very long telemetry value that should wrap or truncate without breaking the panel layout at any width")
                    .addLine("--- subsystems nominal ---")
                    .update();
            dashboard.graphs().add("flywheel rpm", rpm);
            dashboard.graphs().add("target rpm", targetRpm);
            dashboard.graphs().add("battery V",
                    13.4 + 0.5 * Math.sin(t / 20.0));
            dashboard.graphs().add("loop ms", 6.5 + Math.abs(Math.sin(t * 2)));
            if (tick % 20 == 0) {
                Logger.info("Sim", "tick " + tick + " rpm=" + Math.round(rpm));
            }
            if (tick % 100 == 0) {
                Logger.warn("Shooter", "rpm droop under load: "
                        + Math.round(rpm) + " vs target " + Math.round(targetRpm));
            }
            Thread.sleep(100);
        }
    }

    private static void seedLogcat() {
        Logger.info("UtilDashboard", "simulator started");
        Logger.debug("Vision", "ArduCam streaming 640x480, tag 34 tx=1.24");
        Logger.info("Auto", "planner matrix ready: 24 plans");
        Logger.warn("Limelight", "pipeline switch slow: 812 ms");
        Logger.error("Intake", "motor current spike 4.9 A (simulated)");
        Logger.info("Shooter", "flywheel at speed");
        Logger.info("A very long log caption for layout stress",
                "a very long log line that should wrap inside the logcat panel instead of pushing the page sideways on narrow screens");
    }

    private static File makeLogFiles() throws IOException {
        File dir = new File(System.getProperty("java.io.tmpdir"),
                "utildashboard-sim-logs");
        dir.mkdirs();
        String[][] files = {
                {"match-2026-12-17-teleop.log", "412"},
                {"match-2026-12-17-auto-garden-solo.log", "96"},
                {"shooter-characterization-sweep.log", "2048"},
                {"values.csv", "64"},
                {"a-very-long-log-file-name-from-a-full-match-session.log", "1536"},
                {"empty.log", "0"},
        };
        for (String[] spec : files) {
            File file = new File(dir, spec[0]);
            int lines = Integer.parseInt(spec[1]);
            FileWriter writer = new FileWriter(file);
            try {
                for (int i = 0; i < lines; i++) {
                    writer.write("2026-12-17T18:00:00 INFO Sim line " + i + "\n");
                }
            } finally {
                writer.close();
            }
        }
        return dir;
    }
}
