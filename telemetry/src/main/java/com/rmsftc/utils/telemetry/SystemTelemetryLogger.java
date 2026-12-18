package com.rmsftc.utils.telemetry;

/** A {@link TelemetryLogger} that prints each message to standard output. */
public class SystemTelemetryLogger implements TelemetryLogger {

    @Override
    public void log(String message) {
        System.out.println(message);
    }
}
