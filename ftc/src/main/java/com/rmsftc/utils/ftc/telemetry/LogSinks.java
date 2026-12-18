package com.rmsftc.utils.ftc.telemetry;

import android.os.Build;
import android.util.Log;

import com.qualcomm.robotcore.BuildConfig;
import com.qualcomm.robotcore.hardware.HardwareMap;
import com.qualcomm.robotcore.hardware.VoltageSensor;
import com.rmsftc.utils.ftc.dashboard.logger.LoggerPage;
import com.rmsftc.utils.logger.CsvValueLogSystem;
import com.rmsftc.utils.logger.FileLogSystem;
import com.rmsftc.utils.logger.LogFileOptions;
import com.rmsftc.utils.logger.LogLevel;
import com.rmsftc.utils.logger.LogSession;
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
 * <p>For per-OpMode log files with a metadata header (start time,
 * OpMode, FTC SDK and Android versions, battery voltage read from
 * the hardware map), see {@link #sessionFile(HardwareMap, String)}.
 * Core stays pure JVM; this class is where the hardware facts come
 * from.
 *
 * <p>Not to be confused with {@link FtcTelemetryLogger}, which is the
 * telemetry module's {@code AdvancedTelemetryLogger} (HTML lines for menus);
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

    /**
     * A file sink appending to {@code file} with rotation, size-cap,
     * and async options. See {@link LogFileOptions}.
     */
    public static FileLogSystem file(File file, LogFileOptions options)
            throws IOException {
        return new FileLogSystem(file, options);
    }

    /**
     * Session metadata for one OpMode run, filled in from the robot:
     * battery voltage from the first {@link VoltageSensor} reporting
     * a positive voltage, the FTC SDK version, and the Android
     * version/model. Anything unreadable is simply omitted — building
     * a session never fails the OpMode. Add your own entries (app
     * version, alliance, match) by rebuilding from the returned
     * values, or construct a {@link LogSession} directly.
     */
    public static LogSession session(HardwareMap hardwareMap, String opModeName) {
        Objects.requireNonNull(opModeName, "opModeName");
        LogSession.Builder builder = LogSession.builder(opModeName)
                .version("ftcSdk", BuildConfig.SDK_MAJOR_VERSION + "."
                        + BuildConfig.SDK_MINOR_VERSION + "."
                        + BuildConfig.SDK_POINT_VERSION)
                .version("android", Build.VERSION.RELEASE
                        + " (API " + Build.VERSION.SDK_INT + ")")
                .detail("device", Build.MANUFACTURER + " " + Build.MODEL);
        if (hardwareMap != null) {
            try {
                for (VoltageSensor sensor
                        : hardwareMap.getAll(VoltageSensor.class)) {
                    double voltage = sensor.getVoltage();
                    if (voltage > 0) {
                        builder.batteryVoltage(voltage);
                        break;
                    }
                }
            } catch (RuntimeException ignored) {
                // No readable voltage sensor: header omits battery.
            }
        }
        return builder.build();
    }

    /**
     * A per-OpMode log file in {@link FileLogSystem#DEFAULT_DIRECTORY}
     * ({@code /sdcard/FIRST/logs}), named by timestamp and OpMode
     * with the {@link #session(HardwareMap, String)} header at the
     * top. Keep the returned sink to {@code close()} it at OpMode
     * stop.
     */
    public static FileLogSystem sessionFile(HardwareMap hardwareMap,
                                            String opModeName)
            throws IOException {
        return sessionFile(hardwareMap, opModeName,
                new File(FileLogSystem.DEFAULT_DIRECTORY), null);
    }

    /**
     * Like {@link #sessionFile(HardwareMap, String)} in a chosen
     * directory with rotation/size/async options — pass
     * {@code new LogFileOptions().maxFiles(20).maxTotalBytes(...)} to
     * prune older session logs, {@code .asyncQueueCapacity(...)} to
     * write off the OpMode thread.
     */
    public static FileLogSystem sessionFile(HardwareMap hardwareMap,
                                            String opModeName, File directory,
                                            LogFileOptions options)
            throws IOException {
        Objects.requireNonNull(directory, "directory");
        return FileLogSystem.forSession(directory,
                session(hardwareMap, opModeName), options);
    }

    /**
     * A CSV sink for {@link Logger#logValue(String, double)} samples,
     * named after the same session as a {@link #sessionFile} log so
     * the pair sorts together. Attach with
     * {@link Logger#attachValueSink}.
     */
    public static CsvValueLogSystem sessionValueFile(HardwareMap hardwareMap,
                                                     String opModeName,
                                                     File directory,
                                                     LogFileOptions options)
            throws IOException {
        Objects.requireNonNull(directory, "directory");
        return CsvValueLogSystem.forSession(directory,
                session(hardwareMap, opModeName), options);
    }

    /**
     * A CSV value sink appending to {@code file}. See
     * {@link CsvValueLogSystem}.
     */
    public static CsvValueLogSystem valueFile(File file, LogFileOptions options)
            throws IOException {
        return new CsvValueLogSystem(file, options);
    }

    /**
     * The fault registry's one-line summary as a telemetry line
     * ({@code addData("Faults", ...)}); call it each loop or whenever
     * faults change. See {@link Logger#faults()}.
     */
    public static void faultSummary(Telemetry telemetry) {
        Objects.requireNonNull(telemetry, "telemetry");
        telemetry.addData("Faults", Logger.faults().summary());
    }

    /**
     * A UtilDashboard page for downloading (and deleting) the log
     * files in {@code directory} from the browser — the replacement
     * for the old standalone log-download server, which needed its
     * own port. Add it to the dashboard:
     * {@code dashboard.addPage(LogSinks.loggerPage(dir))}. Nothing
     * is served until the dashboard itself is started; check the
     * current FTC game manual and event rules on wireless
     * communication before running one at a competition. See
     * {@link LoggerPage}.
     */
    public static LoggerPage loggerPage(File directory) {
        return new LoggerPage(directory);
    }

    /**
     * {@link #loggerPage(File)} over
     * {@link FileLogSystem#DEFAULT_DIRECTORY}
     * ({@code /sdcard/FIRST/logs}).
     */
    public static LoggerPage loggerPage() {
        return new LoggerPage();
    }

}
