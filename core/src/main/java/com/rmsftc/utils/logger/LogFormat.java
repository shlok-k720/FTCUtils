package com.rmsftc.utils.logger;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The one-line text form of a log event, shared by the file sink and
 * the ring buffer so a dumped line looks exactly like a filed line:
 * {@code 2026-12-15 21:37:04.123 [INFO] [UTILITY] caption: data}.
 * Multi-line data (stack traces) keeps its newlines; only the first
 * line carries the timestamp prefix.
 */
final class LogFormat {
    private LogFormat() {}

    static String format(LogType type, LogLevel level, String caption,
                         String data, double timeStampMs) {
        // SimpleDateFormat is not thread-safe; one per call is cheap
        // next to the file write it feeds, and log volume is filtered.
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                .format(new Date((long) timeStampMs));
        return stamp + " [" + level.name() + "] [" + type.label() + "] "
                + caption + ": " + data;
    }
}
