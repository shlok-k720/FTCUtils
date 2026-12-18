package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.PanelPageGroup;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The DriverStation page: OpMode control, telemetry, graph,
 * config, and logcat as panels on one page
 * ({@code /driverstation}), the way the FTC Driver Station app
 * puts driving controls and telemetry on one screen. Home and
 * Log Files stay separate pages; this is one of the three
 * default pages {@code addDefaultPages()} installs.
 *
 * <p>It is a {@link PanelPageGroup} with two independent masonry
 * columns (Graph the fixed gap under OpModes, Telemetry the
 * same gap under Config — not row-aligned, no dead space):
 *
 * <pre>
 * +------------------+------------------+
 * | OpModes          | Config           |
 * +------------------+------------------+
 * | Graph            | Telemetry        |
 * +------------------+------------------+
 * | Logcat (full width)                 |
 * +-------------------------------------+
 * | Gamepads (full width)               |
 * +-------------------------------------+
 * </pre>
 *
 * Camera pages ({@link LimelightPage}, {@link OpenCvCameraPage})
 * are not default panels — a robot may have no camera and a
 * feed costs bandwidth — but passing them in the custom panel
 * set places them full-width under Gamepads (rows 4 and 5).
 *
 * On narrow screens the grid collapses to one column. Unless
 * locked ({@link #locked(boolean)} or the dashboard-wide
 * {@code UtilDashboard.locked(true)}), browsers can drag panels
 * by their title handle to rearrange them; the arrangement
 * persists per browser and Reset restores this layout.
 *
 * <p>Each panel is the same component class that used to be a
 * standalone default page ({@link OpModePage},
 * {@link TelemetryPage}, {@link GraphPage}, {@link ConfigPage},
 * {@link LogcatPage}, {@link GamepadPage}); they keep working if added directly
 * with {@code addPage(...)}, but by default they only appear
 * here. Panel APIs nest under this page —
 * {@code /api/page/driverstation/<panel>/...} behaves exactly
 * like the old standalone routes — and WebSocket messages
 * address a panel with a {@code "panel"} field (see
 * {@link com.rmsftc.utils.ftc.dashboard.PageGroup}).
 */
public class DriverStationPage extends PanelPageGroup {

    /** Panel ids in display order. */
    public static final List<String> PANEL_IDS = Collections.unmodifiableList(
            Arrays.asList("opmodes", "telemetry", "graph", "config", "logcat",
                    "gamepad"));

    /** The six built-in panels in the default grid. */
    public DriverStationPage() {
        this(new OpModePage(), new TelemetryPage(), new GraphPage(),
                new ConfigPage(), new LogcatPage(), new GamepadPage());
    }

    /**
     * A DriverStation over a custom panel set. Known panel ids
     * keep their default grid spots; unknown panels flow in
     * below the grid. Panel ids must be unique and non-empty.
     */
    public DriverStationPage(Page... panels) {
        super("driverstation", "DriverStation");
        description("OpModes, telemetry, graph, config, logcat, and gamepads on one page.");
        order(10);
        columns(2);
        gap(GAP_PX);
        if (panels == null || panels.length == 0) {
            throw new IllegalArgumentException(
                    "DriverStationPage needs at least one panel");
        }
        for (Page panel : panels) {
            add(panel);
        }
        int extraRow = 6;
        int extraColumn = 0;
        for (Page panel : panels) {
            if ("opmodes".equals(panel.id())) {
                place(panel, 0, 0);
            } else if ("config".equals(panel.id())) {
                place(panel, 0, 1);
            } else if ("graph".equals(panel.id())) {
                place(panel, 1, 0);
            } else if ("telemetry".equals(panel.id())) {
                place(panel, 1, 1);
            } else if ("logcat".equals(panel.id())) {
                place(panel, 2, 0, 1, 2);
            } else if ("gamepad".equals(panel.id())) {
                place(panel, 3, 0, 1, 2);
            } else if ("limelight".equals(panel.id())) {
                place(panel, 4, 0, 1, 2);
            } else if ("opencv-camera".equals(panel.id())) {
                place(panel, 5, 0, 1, 2);
            } else {
                place(panel, extraRow, extraColumn);
                extraColumn++;
                if (extraColumn >= 2) {
                    extraColumn = 0;
                    extraRow++;
                }
            }
        }
    }

    @Override
    public DriverStationPage locked(boolean locked) {
        super.locked(locked);
        return this;
    }
}
