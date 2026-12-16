package com.rmsftc.utils.ftc.utils;

import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;

import com.rmsftc.utils.logger.Logger;

import org.firstinspires.ftc.robotcore.external.Telemetry;

import java.io.IOException;

import dev.frozenmilk.sinister.sdk.apphooks.OnCreateEventLoop;
import dev.frozenmilk.sinister.sdk.apphooks.OnDestroy;

public class Hooks {
    private static final Object serverLock = new Object();

    @SuppressWarnings("StaticFieldLeak")
    private static volatile OpModeManagerImpl opModeManager;
    //private static volatile WebServer server;
    //private static volatile WebSocketServer wsServer;
    private static final OnCreateEventLoop onCreateEventLoop = (context, eventLoop) ->
    {
        synchronized (serverLock) {
            stop();
            opModeManager = eventLoop.getOpModeManager();
            Storage.instance = new Storage(context);
            Logger.info("com.rmsftc.utils: Hooks", "event loop created; storage ready");
            //ImageRegistrar.assets = context.getAssets();
            //server = new WebServer(context.getAssets());
            //wsServer = new WebSocketServer();
//            try {
                //server.start();
                //wsServer.start(Integer.MAX_VALUE);
//            } catch (IOException e) {
//                stop();
//                throw new RuntimeException(e);
//            }
        }
    };

    private static final OnDestroy onDestroy = context -> {
        synchronized (serverLock) {
            stop();
            Storage.instance = null;
            opModeManager = null;
            Logger.info("com.rmsftc.utils: Hooks", "destroyed; storage and op mode manager cleared");
        }
    };

    private static void stop() {
        //TuningSession.abort();
        //if (wsServer != null) {
            //wsServer.stop();
            //wsServer = null;
       // }
        //if (server != null) {
         //   server.stop();
         //   server = null;
       // }
    }

    public static OpModeManagerImpl getOpModeManager() {
        return opModeManager;
    }

    public static void injectCustomTelemetry(Telemetry customTelemetry) {
        if (opModeManager != null) {
            opModeManager.getActiveOpMode().telemetry = customTelemetry; // todo multiple telemetry
            Logger.debug("com.rmsftc.utils: Hooks", "custom telemetry injected");
        } else {
            // Was a silent no-op: the caller believes telemetry is
            // wired up when nothing happened.
            Logger.warn("com.rmsftc.utils: Hooks",
                    "injectCustomTelemetry called before the event loop exists; ignored");
        }
    }
}
