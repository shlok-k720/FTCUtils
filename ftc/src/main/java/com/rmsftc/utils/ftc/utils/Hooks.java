package com.rmsftc.utils.ftc.utils;

import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;
import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.rmsftc.utils.logger.Logger;

import org.firstinspires.ftc.robotcore.external.Telemetry;
import dev.frozenmilk.sinister.sdk.apphooks.OnCreateEventLoop;
import dev.frozenmilk.sinister.sdk.apphooks.OnDestroy;

public class Hooks {
    private static final Object serverLock = new Object();

    @SuppressWarnings("StaticFieldLeak")
    private static volatile OpModeManagerImpl opModeManager;
    private static final OnCreateEventLoop onCreateEventLoop = (context, eventLoop) ->
    {
        synchronized (serverLock) {
            stop();
            opModeManager = eventLoop.getOpModeManager();
            Storage.instance = new Storage(context);
            Logger.info("com.rmsftc.utils: Hooks", "event loop created; storage ready");
        }
    };

    private static final OnDestroy onDestroy = context -> {
        synchronized (serverLock) {
            stop();
            // Storage.instance is kept: SharedPreferences outlive the activity,
            // and nulling it would NPE any thread still saving during teardown.
            opModeManager = null;
            Logger.info("com.rmsftc.utils: Hooks", "destroyed; op mode manager cleared");
        }
    };

    private static void stop() {

    }

    /**
     * Returns the active FTC OpMode manager, or {@code null} when the
     * event loop is not available.
     */
    public static OpModeManagerImpl getOpModeManager() {
        return opModeManager;
    }

    /**
     * Installs custom telemetry on the active user OpMode. A call made
     * with no active user OpMode leaves telemetry unchanged and logs a warning.
     */
    public static void injectCustomTelemetry(Telemetry customTelemetry) {
        OpModeManagerImpl manager = opModeManager;
        OpMode active = manager == null ? null : manager.getActiveOpMode();
        // With nothing running the SDK's idle "$Stop$Robot$" OpMode is active;
        // injecting there would be lost and leave it writing to stale telemetry.
        if (active instanceof OpModeManagerImpl.DefaultOpMode
                || OpModeManagerImpl.DEFAULT_OP_MODE_NAME.equals(manager == null ? null : manager.getActiveOpModeName())) {
            active = null;
        }
        if (active != null) {
            active.telemetry = customTelemetry;
            Logger.debug("com.rmsftc.utils: Hooks", "custom telemetry injected");
        } else {
            // Was a silent no-op: the caller believes telemetry is
            // wired up when nothing happened.
            Logger.warn("com.rmsftc.utils: Hooks",
                    "injectCustomTelemetry called without an active OpMode; ignored");
        }
    }
}
