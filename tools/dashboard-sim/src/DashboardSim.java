import com.rmsftc.utils.ftc.dashboard.DashboardConfig;
import com.rmsftc.utils.ftc.dashboard.OpModeControl;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.PanelPageGroup;
import com.rmsftc.utils.ftc.dashboard.AccordionPageGroup;
import com.rmsftc.utils.ftc.dashboard.GridPageGroup;
import com.rmsftc.utils.ftc.dashboard.SequentialPageGroup;
import com.rmsftc.utils.ftc.dashboard.SplitPageGroup;
import com.rmsftc.utils.ftc.dashboard.TabPageGroup;
import com.rmsftc.utils.ftc.dashboard.pages.ConfigPage;
import com.rmsftc.utils.ftc.dashboard.pages.DriverStationPage;
import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.hardware.Gamepad;
import com.rmsftc.utils.ftc.dashboard.pages.GamepadPage;
import com.rmsftc.utils.ftc.dashboard.pages.GraphPage;
import com.rmsftc.utils.ftc.dashboard.pages.LimelightPage;
import com.rmsftc.utils.ftc.dashboard.pages.LogcatPage;
import com.rmsftc.utils.ftc.dashboard.pages.OpenCvCameraPage;
import com.rmsftc.utils.ftc.dashboard.pages.OpModePage;
import com.rmsftc.utils.ftc.dashboard.pages.TelemetryPage;
import com.rmsftc.utils.ftc.dashboard.UtilDashboard;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import javax.imageio.ImageIO;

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
        boolean locked = args.length > 1 && "locked".equals(args[1]);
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

        // Desktop has no Android logcat: swap in a DriverStation
        // whose Logcat panel reads a fake logcat process printing
        // threadtime lines from many tags/pids, like the real
        // stream (SDK, user code, System.out, FTCUtils Logger).
        // Mock active OpMode + physical gamepads. A thread copies
        // the physical pads into the OpMode's gamepad fields every
        // 50 ms, exactly like the SDK — so browser control complete takeover
        // (VirtualGamepad.copy) is exercised for real.
        OpMode mockOpMode = new OpMode();
        Gamepad physical1 = new Gamepad();
        Gamepad physical2 = new Gamepad();
        Thread padThread = new Thread(() -> {
            long start = System.currentTimeMillis();
            while (true) {
                double t = (System.currentTimeMillis() - start) / 1000.0;
                physical1.left_stick_x = (float) (0.6 * Math.sin(t / 2.0));
                physical1.left_stick_y = (float) (0.6 * Math.cos(t / 2.0));
                physical1.right_trigger =
                        (float) (0.5 + 0.5 * Math.sin(t));
                physical1.a = ((int) t) % 4 == 0;
                physical2.right_stick_x =
                        (float) (0.8 * Math.sin(t / 3.0));
                physical2.dpad_up = ((int) t) % 5 == 0;
                mockOpMode.gamepad1.copy(physical1);
                mockOpMode.gamepad2.copy(physical2);
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "sim-gamepads");
        padThread.setDaemon(true);
        padThread.start();

        dashboard.addPage(new DriverStationPage(
                new OpModePage(), new TelemetryPage(), new GraphPage(),
                new ConfigPage(),
                new LogcatPage(LogcatPage.DEFAULT_CAPACITY,
                        "/bin/sh", "-c", FAKE_LOGCAT),
                new GamepadPage(() -> mockOpMode)));

        // A custom panel group + a sequential group, to eyeball
        // the generic PageGroup layouts (drag handles, grid,
        // stacking) next to the DriverStation.
        dashboard.addPage(new PanelPageGroup("pit", "Pit")
                .description("Custom PanelPageGroup example.")
                .order(20)
                .columns(2)
                .place(new TelemetryPage(), 0, 0)
                .place(new GraphPage(), 0, 1)
                .place(new Page() {
                    @Override
                    public String id() {
                        return "notes";
                    }

                    @Override
                    public String title() {
                        return "Notes";
                    }

                    @Override
                    public String html() {
                        return "<div class=\"card\">Custom HTML panel "
                                + "inside a PanelPageGroup.</div>";
                    }
                }, 1, 0, 1, 2));
        dashboard.addPage(new SequentialPageGroup("stack", "Stack")
                .description("Custom SequentialPageGroup example.")
                .order(21)
                .add(new TelemetryPage())
                .add(new GraphPage()));
        dashboard.addPage(new TabPageGroup("tabs", "Tabs",
                new TelemetryPage(), new GraphPage(),
                new ConfigPage())
                .description("TabPageGroup example.")
                .order(22)
                .activeTab("graph"));
        dashboard.addPage(new SplitPageGroup("split", "Split",
                new TelemetryPage(), new GraphPage())
                .description("SplitPageGroup example (drag the divider).")
                .order(23)
                .ratio(0.4));
        dashboard.addPage(new AccordionPageGroup("accordion", "Accordion",
                new OpModePage(), new ConfigPage(),
                new LogcatPage(LogcatPage.DEFAULT_CAPACITY,
                        "/bin/sh", "-c", FAKE_LOGCAT))
                .description("AccordionPageGroup example.")
                .order(24)
                .open("opmodes"));
        dashboard.addPage(new GridPageGroup("grid", "Grid",
                new TelemetryPage(), new GraphPage(),
                new OpModePage(), new ConfigPage())
                .description("GridPageGroup example.")
                .order(25)
                .columns(2));
        // Sample camera pages with generated feeds: a mock
        // Limelight MJPEG server on port+1 (proxied by
        // LimelightPage like the real 172.29.0.1:5800) and an
        // OpenCV page fed pushed JPEG frames like a pipeline.
        int limelightPort = startMockLimelight(port + 1);
        dashboard.addPage(new LimelightPage(
                "127.0.0.1", limelightPort, "/"));
        OpenCvCameraPage openCv = new OpenCvCameraPage()
                .fps(15).resolution(640, 480);
        dashboard.addPage(openCv);
        Thread cameraThread = new Thread(() -> {
            long start = System.currentTimeMillis();
            while (true) {
                double t = (System.currentTimeMillis() - start) / 1000.0;
                openCv.pushFrame(mockFrame("ArduCam (OpenCV sim)",
                        t, new Color(24, 60, 110)));
                try {
                    Thread.sleep(66);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "sim-opencv-camera");
        cameraThread.setDaemon(true);
        cameraThread.start();

        if (locked) {
            dashboard.locked(true);
        }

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
                appendSimLog(logDir, tick, rpm);
            }
            Thread.sleep(100);
        }
    }


    /** One generated camera frame (moving target + timestamp). */
    private static byte[] mockFrame(String label, double t, Color bg) {
        BufferedImage image = new BufferedImage(
                640, 480, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(bg);
        g.fillRect(0, 0, 640, 480);
        g.setColor(new Color(40, 90, 60));
        for (int i = 0; i < 6; i++) {
            g.fillOval(40 + i * 100, 360, 60, 60);
        }
        int tx = (int) (320 + 220 * Math.sin(t * 0.7));
        int ty = (int) (200 + 90 * Math.cos(t * 1.1));
        g.setColor(Color.YELLOW);
        g.fillOval(tx - 26, ty - 26, 52, 52);
        g.setColor(Color.WHITE);
        g.drawRect(tx - 40, ty - 40, 80, 80);
        g.setFont(new Font("SansSerif", Font.BOLD, 26));
        g.drawString(label, 24, 42);
        g.setFont(new Font("SansSerif", Font.PLAIN, 20));
        g.drawString(String.format(Locale.US, "t=%.1fs tx=%d ty=%d",
                t, tx - 320, ty - 240), 24, 74);
        g.dispose();
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "jpg", out);
            return out.toByteArray();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    /** Mock Limelight: MJPEG over HTTP, like port 5800. */
    private static int startMockLimelight(int port) throws IOException {
        ServerSocket server = new ServerSocket(port);
        Thread thread = new Thread(() -> {
            long start = System.currentTimeMillis();
            while (true) {
                try (Socket socket = server.accept()) {
                    byte[] buf = new byte[4096];
                    socket.getInputStream().read(buf);
                    OutputStream out = socket.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\n"
                            + "Content-Type: multipart/x-mixed-replace; "
                            + "boundary=mocklimelight\r\n\r\n")
                            .getBytes("US-ASCII"));
                    while (true) {
                        double t = (System.currentTimeMillis() - start)
                                / 1000.0;
                        byte[] jpeg = mockFrame("Limelight (sim)",
                                t, new Color(70, 40, 90));
                        out.write(("--mocklimelight\r\n"
                                + "Content-Type: image/jpeg\r\n"
                                + "Content-Length: " + jpeg.length
                                + "\r\n\r\n").getBytes("US-ASCII"));
                        out.write(jpeg);
                        out.write("\r\n".getBytes("US-ASCII"));
                        out.flush();
                        Thread.sleep(66);
                    }
                } catch (Exception e) {
                    // Viewer disconnected; accept the next one.
                }
            }
        }, "sim-limelight");
        thread.setDaemon(true);
        thread.start();
        return port;
    }

    /**
     * Stand-in for {@code logcat -v threadtime}: seed lines from
     * many tags/pids/levels, then a live tick every 2 seconds.
     */
    private static final String FAKE_LOGCAT =
            "emit() { printf '%s %5d %5d %s %s: %s\\n' \"$(date '+%m-%d %H:%M:%S.000')\" \"$1\" \"$2\" \"$3\" \"$4\" \"$5\"; };"
            + " echo '--------- beginning of main';"
            + " emit 1234 1300 I RobotCore 'FTC Robot Controller starting';"
            + " emit 1234 1300 D Vision 'ArduCam streaming 640x480, tag 34 tx=1.24';"
            + " emit 1234 1400 I Auto 'planner matrix ready: 24 plans';"
            + " emit 1234 1400 W Limelight 'pipeline switch slow: 812 ms';"
            + " emit 1234 1500 E Intake 'motor current spike 4.9 A (simulated)';"
            + " emit 1234 1500 I System.out 'hello from user code';"
            + " emit 1234 1600 I FTCUtils '[INFO] Shooter: flywheel at speed';"
            + " emit 1234 1600 V Pinpoint 'odo tick x=70.75 y=70.75 h=0.0';"
            + " emit 1234 1700 I LongTagForLayoutStress 'a very long log line that should wrap inside the logcat panel instead of pushing the page sideways on narrow screens';"
            + " i=0; while true; do sleep 2; i=$((i+1));"
            + " emit 1234 1400 I FTCUtils \"[INFO] Sim: tick $i\";"
            + " if [ $((i % 5)) -eq 0 ]; then"
            + " emit 1234 1400 W Shooter 'rpm droop under load'; fi;"
            + " done";

    private static String stamp(long epochMs) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                .format(new Date(epochMs));
    }

    /** One LogFormat-shaped line: stamp [LEVEL] [TYPE] caption: data. */
    private static String logLine(long epochMs, String level, String type,
                                  String caption, String data) {
        return stamp(epochMs) + " [" + level + "] [" + type + "] "
                + caption + ": " + data + "\n";
    }

    private static final String[] SIM_TYPES =
            {"UTILITY", "CMD2", "FTC", "VISION", "SHOOTER", "DRIVE"};

    private static String simLines(long baseMs, int lines, String caption) {
        StringBuilder out = new StringBuilder();
        out.append("# FTCUtils log session\n");
        out.append("# OpMode: ").append(caption).append("\n");
        for (int i = 0; i < lines; i++) {
            String level = i % 97 == 50 ? "ERROR"
                    : i % 23 == 11 ? "WARN"
                    : i % 7 == 3 ? "DEBUG" : "INFO";
            String type = SIM_TYPES[i % SIM_TYPES.length];
            out.append(logLine(baseMs + i * 137L, level, type, caption,
                    "line " + i + " rpm=" + (3000 + (i * 37) % 400)
                            + " pose=(" + (i % 72) + ".5, " + (i % 60)
                            + ".25) loop=" + (5 + i % 4) + ".2ms"));
            if (i == lines / 2) {
                // A stack trace: continuation lines carry no prefix,
                // the viewer must keep them with their ERROR line.
                out.append(logLine(baseMs + i * 137L + 5, "ERROR", "FTC",
                        "Intake", "motor current spike 4.9 A (simulated)"));
                out.append("java.lang.IllegalStateException: simulated fault\n");
                out.append("\tat com.rmsftc.chimera.Intake.loop(Intake.java:87)\n");
                out.append("\tat com.rmsftc.chimera.Robot.update(Robot.java:142)\n");
            }
        }
        return out.toString();
    }

    /** Appends to the teleop log while the sim runs (Follow tail). */
    private static void appendSimLog(File logDir, int tick, double rpm) {
        File file = new File(logDir, "match-2026-12-17-teleop.log");
        try {
            FileWriter writer = new FileWriter(file, true);
            try {
                String level = tick % 200 == 0 ? "WARN" : "INFO";
                writer.write(logLine(System.currentTimeMillis(), level,
                        "SHOOTER", "Sim",
                        "live tick " + tick + " rpm=" + Math.round(rpm)));
            } finally {
                writer.close();
            }
        } catch (IOException ignored) {
            // Sim only; a failed append just means nothing to follow.
        }
    }

    private static File makeLogFiles() throws IOException {
        File dir = new File(System.getProperty("java.io.tmpdir"),
                "utildashboard-sim-logs");
        dir.mkdirs();
        long base = System.currentTimeMillis() - 3600_000L;
        // name -> contents. The sweep file is deliberately larger
        // than one 256 KB viewer chunk so tail + load-earlier show.
        String[][] files = {
                {"match-2026-12-17-teleop.log",
                        simLines(base, 412, "Main TeleOp")},
                {"match-2026-12-17-auto-garden-solo.log",
                        simLines(base, 96, "Garden Solo")},
                {"shooter-characterization-sweep.log",
                        simLines(base, 12000, "Shooter Characterization")},
                {"a-very-long-log-file-name-from-a-full-match-session.log",
                        simLines(base, 1536, "Full Session")},
                {"empty.log", ""},
        };
        for (String[] spec : files) {
            FileWriter writer = new FileWriter(new File(dir, spec[0]));
            try {
                writer.write(spec[1]);
            } finally {
                writer.close();
            }
        }
        FileWriter csv = new FileWriter(new File(dir, "values.csv"));
        try {
            csv.write("timestamp_ms,name,value\n");
            for (int i = 0; i < 64; i++) {
                csv.write((base + i * 1000L) + ",shooter_rpm,"
                        + (3000 + (i * 53) % 300) + "\n");
            }
        } finally {
            csv.close();
        }
        return dir;
    }
}
