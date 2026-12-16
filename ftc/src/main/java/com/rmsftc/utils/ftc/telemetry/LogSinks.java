package com.rmsftc.utils.ftc.telemetry;

import android.util.Log;

import com.rmsftc.utils.logger.FileLogSystem;
import com.rmsftc.utils.logger.LogLevel;
import com.rmsftc.utils.logger.LogSystem;
import com.rmsftc.utils.logger.LogType;
import com.rmsftc.utils.logger.Logger;

import java.io.File;
import java.io.IOException;

import org.firstinspires.ftc.robotcore.external.Telemetry;

import java.util.Objects;

/**
 * Ready-made {@link LogSystem} sinks for the core {@link Logger}:
 * driver-station/dashboard telemetry, Android logcat, and a file on
 * Control Hub storage. Attach them at OpMode init and every delivered
 * {@code Logger} event in the robot code and in this library reaches
 * them:
 *
 * <pre>
 * Logger.attachLogger(LogSinks.telemetry(telemetry));
 * Logger.attachLogger(LogSinks.logcat());
 * Logger.attachLogger(LogSinks.file());
 * </pre>
 *
 * <p>Telemetry stays quiet by default: {@link Logger}'s
 * {@link LogType} filtering delivers only {@link LogType#UTILITY}
 * events plus WARN/ERROR of any type, so verbose subsystems tagged
 * with their own type do not clutter the driver station until
 * {@code Logger.enableType(...)} opts them in. The same filtering
 * applies to the logcat and file sinks.
 *
 * <p>Not to be confused with {@link TelemetryLogger}, which is the
 * telemetry module's {@code AdvancedLogger} (HTML lines for menus);
 * these sinks are for the core logger bus.
 */
public final class LogSinks {
    private LogSinks() {}

    /**
     * A sink rendering each event as one telemetry line per caption
     * ({@code addData(caption, "[LEVEL] data")}, with the
     * {@link LogType} name added for non-UTILITY types), so the latest event
     * for a caption replaces the previous one instead of flooding the
     * driver station with one line per event. For the full event
     * history, use {@link #logcat()} alongside it.
     */
    public static LogSystem telemetry(Telemetry telemetry) {
        Objects.requireNonNull(telemetry, "telemetry");
        return new LogSystem() {
            @Override
            public void log(String caption, String data, double timeStampMs) {
                log(LogType.UTILITY, LogLevel.INFO, caption, data, timeStampMs);
            }

            @Override
            public void log(LogType type, LogLevel level, String caption,
                            String data, double timeStampMs) {
                // Type shown only when it is not the default: UTILITY
                // is the common case and would just be clutter.
                String prefix = type == LogType.UTILITY
                        ? "[" + level + "] "
                        : "[" + level + " " + type.label() + "] ";
                telemetry.addData(caption, prefix + data);
            }
        };
    }

    /** A logcat sink tagged {@code "FTCUtils"}. See {@link #logcat(String)}. */
    public static LogSystem logcat() {
        return logcat("FTCUtils");
    }

    /**
     * A sink writing every event to Android logcat at the matching
     * priority (DEBUG&rarr;{@code Log.d}, INFO&rarr;{@code Log.i},
     * WARN&rarr;{@code Log.w}, ERROR&rarr;{@code Log.e}), as
     * {@code "caption: data"} under {@code tag}. Logcat keeps the full
     * history, including events from before telemetry was attached.
     */
    public static LogSystem logcat(String tag) {
        Objects.requireNonNull(tag, "tag");
        return new LogSystem() {
            @Override
            public void log(String caption, String data, double timeStampMs) {
                log(LogType.UTILITY, LogLevel.INFO, caption, data, timeStampMs);
            }

            @Override
            public void log(LogType type, LogLevel level, String caption,
                            String data, double timeStampMs) {
                String message = (type == LogType.UTILITY
                        ? "" : "[" + type.label() + "] ") + caption + ": " + data;
                switch (level) {
                    case DEBUG:
                        Log.d(tag, message);
                        break;
                    case WARN:
                        Log.w(tag, message);
                        break;
                    case ERROR:
                        Log.e(tag, message);
                        break;
                    case INFO:
                    default:
                        Log.i(tag, message);
                        break;
                }
            }
        };
    }

    /**
     * A file sink appending to {@link FileLogSystem#DEFAULT_PATH}
     * ({@code /sdcard/FIRST/ftcutils.log}). Keep the returned
     * {@link FileLogSystem} to {@code close()} it at OpMode stop.
     */
    public static FileLogSystem file() throws IOException {
        return new FileLogSystem();
    }

    /**
     * A file sink appending to {@code file}. Keep the returned
     * {@link FileLogSystem} to {@code close()} it at OpMode stop.
     */
    public static FileLogSystem file(File file) throws IOException {
        return new FileLogSystem(file);
    }
}
