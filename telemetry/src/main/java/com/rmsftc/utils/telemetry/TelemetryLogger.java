package com.rmsftc.utils.telemetry;

/**
 * A sink for telemetry display lines: {@link #log(String)} shows one line
 * of text somewhere a human reads it (driver station, dashboard, a menu).
 *
 * <p>Not to be confused with {@code com.rmsftc.utils.logger.Logger}, the
 * log system: that one is a static event bus with levels, types, and file/
 * logcat sinks for recording what happened. {@code TelemetryLogger} is the
 * display side — menus and status text rendered through
 * {@link com.rmsftc.utils.telemetry.selection.Prompter} and friends. If you
 * are recording events, you want {@code Logger}; if you are showing lines
 * on a screen, you want this.
 *
 * <p>Implementations: {@link SystemTelemetryLogger} (stdout),
 * {@link StringTelemetryLogger} (collects in memory),
 * {@link MultipleTelemetryLogger} (fan-out), and
 * {@link com.rmsftc.utils.telemetry.html.HtmlTelemetryLogger} /
 * {@code com.rmsftc.utils.ftc.telemetry.FtcTelemetryLogger} for HTML and
 * FTC telemetry.
 */
public interface TelemetryLogger {
    void log(String message);
}
