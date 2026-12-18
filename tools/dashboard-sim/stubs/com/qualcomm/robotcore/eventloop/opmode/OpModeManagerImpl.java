// SIMULATOR STUB — not the FTC SDK. Just enough of the SDK surface for
// the dashboard sources to compile and run on a desktop JVM. Never
// shipped: tools/ is not a Gradle module and no artifact includes it.
package com.qualcomm.robotcore.eventloop.opmode;

public class OpModeManagerImpl {
    public static final String DEFAULT_OP_MODE_NAME = "$Stop$Robot$";

    public OpMode getActiveOpMode() {
        return null;
    }

    public String getActiveOpModeName() {
        return DEFAULT_OP_MODE_NAME;
    }

    public void initOpMode(String name) {
    }

    public void startActiveOpMode() {
    }

    public void stopActiveOpMode() {
    }
}
