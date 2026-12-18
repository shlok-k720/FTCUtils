package com.rmsftc.utils.ftc.dashboard;

import java.util.List;

/**
 * Starting/stopping OpModes from the dashboard.
 *
 * <p>The real implementation is {@link FtcOpModeControl}; this interface
 * exists so pages and tests can substitute a fake. All methods are
 * null-safe and report failure by returning {@code false} / an empty
 * list / {@code "unavailable"} rather than throwing, because the robot
 * event loop may not exist yet when the dashboard starts.
 */
public interface OpModeControl {

    /** One OpMode as listed on the dashboard. */
    final class OpModeInfo {
        public final String name;
        /** Annotation group ("Default" when ungrouped), may be empty. */
        public final String group;
        /** "autonomous" / "teleop" / "utility" / "" when unknown. */
        public final String type;
        public final String description;

        public OpModeInfo(String name, String group, String type, String description) {
            this.name = name == null ? "" : name;
            this.group = group == null ? "" : group;
            this.type = type == null ? "" : type;
            this.description = description == null ? "" : description;
        }
    }

    /** Names of OpModes that can be init'ed, sorted for display. Never null. */
    List<String> opModeNames();

    /**
     * OpModes with group/type metadata for grouped display (Panels /
     * FTC Dashboard style). Defaults to name-only entries.
     */
    default java.util.List<OpModeInfo> opModeInfos() {
        java.util.List<OpModeInfo> infos = new java.util.ArrayList<>();
        List<String> names = opModeNames();
        if (names != null) {
            for (String name : names) {
                infos.add(new OpModeInfo(name, "", "", ""));
            }
        }
        return infos;
    }

    /** Name of the active OpMode, or null if none / unknown. */
    String activeName();

    /**
     * One of {@code "unavailable"} (no OpMode manager yet),
     * {@code "stopped"} (the default stop OpMode is active),
     * {@code "init"} (init'ed, waiting for start), {@code "running"},
     * or {@code "unknown"}.
     */
    String state();

    /**
     * Inits the named OpMode (the dashboard equivalent of selecting it
     * and pressing INIT on the Driver Station).
     *
     * @return false if unavailable or the init request failed
     */
    boolean init(String name);

    /** Starts the init'ed OpMode. @return false if unavailable or it failed */
    boolean start();

    /** Stops the active OpMode. @return false if unavailable or it failed */
    boolean stop();

    /**
     * {@code {"available":true,"state":"init","active":"MyAuto",
     * "opModes":[{"name":"MyAuto","group":"Default","type":"autonomous",
     * "description":""}]}} — {@code active} is null when no OpMode is
     * active.
     */
    default String toJson() {
        String active = activeName();
        String state = state();
        StringBuilder sb = new StringBuilder();
        sb.append("{\"available\":").append(!"unavailable".equals(state));
        sb.append(",\"state\":\"").append(Json.escape(state == null ? "unknown" : state)).append('"');
        sb.append(",\"active\":");
        if (active == null) {
            sb.append("null");
        } else {
            sb.append('"').append(Json.escape(active)).append('"');
        }
        sb.append(",\"opModes\":[");
        List<OpModeInfo> infos = opModeInfos();
        if (infos != null) {
            for (int i = 0; i < infos.size(); i++) {
                if (i > 0) sb.append(',');
                OpModeInfo info = infos.get(i);
                sb.append("{\"name\":\"").append(Json.escape(info.name))
                        .append("\",\"group\":\"").append(Json.escape(info.group))
                        .append("\",\"type\":\"").append(Json.escape(info.type))
                        .append("\",\"description\":\"")
                        .append(Json.escape(info.description)).append("\"}");
            }
        }
        sb.append("]}");
        return sb.toString();
    }
}
