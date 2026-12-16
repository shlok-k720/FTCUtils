package com.rmsftc.utils.logger;

/**
 * Captures uncaught exceptions into the log before the process dies:
 * installs a chained {@link Thread.UncaughtExceptionHandler} that
 * logs the stack trace and the ring buffer's last lines through
 * {@link Logger}, flushes every sink (so async file lines reach
 * disk), and then delegates to the handler that was installed before
 * — on the Control Hub that is the Android runtime's handler, whose
 * crash behavior is preserved exactly. Nothing is swallowed.
 *
 * <pre>
 * // At OpMode init (or robot-app startup):
 * CrashCapture.install();
 * Logger.attachLogger(LogSinks.sessionFile(hardwareMap, "RedAuto"));
 * </pre>
 *
 * <p>Installing also enables {@link Logger}'s ring buffer (500 lines,
 * capturing pre-filter DEBUG) if it is not already on, because the
 * last lines before a crash are usually the verbose ones telemetry
 * filtering hid. {@link #install(int)} caps how many of those lines
 * the crash dump includes.
 *
 * <p>Install once, early; installing again is a no-op (it never
 * chains to itself). {@link #uninstall()} restores the previous
 * handler, but only if this handler is still the installed one —
 * a handler installed after ours is left alone.
 */
public final class CrashCapture {
    /** Default cap on ring-buffer lines included in a crash dump. */
    public static final int DEFAULT_LAST_LINES = 500;

    private static Thread.UncaughtExceptionHandler previousHandler;
    private static Thread.UncaughtExceptionHandler ourHandler;
    private static int lastLines = DEFAULT_LAST_LINES;

    private CrashCapture() {}

    /** Installs with the default last-lines cap. Idempotent. */
    public static synchronized void install() {
        install(DEFAULT_LAST_LINES);
    }

    /**
     * Installs the chained handler, dumping at most {@code lastLines}
     * ring-buffer lines per crash (0 dumps none). Idempotent: a
     * second call only updates the cap.
     */
    public static synchronized void install(int lastLines) {
        if (lastLines < 0) {
            throw new IllegalArgumentException("lastLines < 0");
        }
        CrashCapture.lastLines = lastLines;
        Logger.enableRingBufferIfAbsent();
        if (ourHandler != null
                && Thread.getDefaultUncaughtExceptionHandler() == ourHandler) {
            return;
        }
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        ourHandler = new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable error) {
                handle(thread, error);
            }
        };
        Thread.setDefaultUncaughtExceptionHandler(ourHandler);
    }

    /**
     * Restores the previous handler when ours is still installed.
     * Returns true when it uninstalled.
     */
    public static synchronized boolean uninstall() {
        if (ourHandler == null
                || Thread.getDefaultUncaughtExceptionHandler() != ourHandler) {
            return false;
        }
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        ourHandler = null;
        previousHandler = null;
        return true;
    }

    public static synchronized boolean isInstalled() {
        return ourHandler != null
                && Thread.getDefaultUncaughtExceptionHandler() == ourHandler;
    }

    /** The handler crashes delegate to after logging, or null. */
    public static synchronized Thread.UncaughtExceptionHandler getPreviousHandler() {
        return previousHandler;
    }

    private static void handle(Thread thread, Throwable error) {
        Thread.UncaughtExceptionHandler previous;
        int cap;
        synchronized (CrashCapture.class) {
            previous = previousHandler;
            cap = lastLines;
        }
        try {
            Logger.dispatchCrash(thread, error, cap);
        } catch (Throwable ignored) {
            // Logging the crash must never mask the crash itself.
        }
        if (previous != null) {
            previous.uncaughtException(thread, error);
        } else {
            // No runtime handler to delegate to (plain JVM): keep the
            // default behavior of printing the trace.
            System.err.println("Exception in thread \"" + thread.getName() + "\"");
            error.printStackTrace(System.err);
        }
    }
}
