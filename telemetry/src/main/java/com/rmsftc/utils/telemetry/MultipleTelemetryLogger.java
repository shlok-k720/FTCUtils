package com.rmsftc.utils.telemetry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** A {@link TelemetryLogger} that forwards every message to several loggers. */
public class MultipleTelemetryLogger implements TelemetryLogger {
    private final List<TelemetryLogger> loggers = new ArrayList<>();

    public MultipleTelemetryLogger(TelemetryLogger... loggers) {
        for (TelemetryLogger logger : loggers) {
            add(logger);
        }
    }

    public MultipleTelemetryLogger add(TelemetryLogger logger) {
        loggers.add(Objects.requireNonNull(logger, "logger"));
        return this;
    }

    @Override
    public void log(String message) {
        // Every logger gets the message even if one throws; the first
        // failure is rethrown afterwards so it is not silently lost.
        // (This module has no core dependency, so it cannot report the
        // failure through com.rmsftc.utils.logger.Logger itself.)
        RuntimeException firstFailure = null;
        for (TelemetryLogger logger : loggers) {
            try {
                logger.log(message);
            } catch (RuntimeException e) {
                if (firstFailure == null) {
                    firstFailure = e;
                }
            }
        }
        if (firstFailure != null) {
            throw firstFailure;
        }
    }

    /** Convenience factory, mirroring the constructor. */
    public static MultipleTelemetryLogger of(TelemetryLogger... loggers) {
        return new MultipleTelemetryLogger(loggers);
    }

    @Override
    public String toString() {
        return "MultipleTelemetryLogger" + Arrays.toString(loggers.toArray());
    }
}
