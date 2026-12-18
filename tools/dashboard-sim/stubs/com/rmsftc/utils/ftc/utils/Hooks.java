// SIMULATOR STUB — shadows the real Hooks (which needs Sinister/Android)
// so the dashboard sources compile on a desktop JVM. Never shipped:
// tools/ is not a Gradle module and no artifact includes it.
package com.rmsftc.utils.ftc.utils;

import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;

import org.firstinspires.ftc.robotcore.external.Telemetry;

public final class Hooks {

    private Hooks() {
    }

    /** No robot event loop on desktop: always unavailable. */
    public static OpModeManagerImpl getOpModeManager() {
        return null;
    }

    /** No active OpMode to inject into on desktop: no-op. */
    public static void injectCustomTelemetry(Telemetry customTelemetry) {
    }
}
