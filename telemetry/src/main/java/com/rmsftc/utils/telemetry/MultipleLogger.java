package com.rmsftc.utils.telemetry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** A {@link Logger} that forwards every message to several loggers. */
public class MultipleLogger implements Logger {
    private final List<Logger> loggers = new ArrayList<>();

    public MultipleLogger(Logger... loggers) {
        for (Logger logger : loggers) {
            add(logger);
        }
    }

    public MultipleLogger add(Logger logger) {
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
        for (Logger logger : loggers) {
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
    public static MultipleLogger of(Logger... loggers) {
        return new MultipleLogger(loggers);
    }

    @Override
    public String toString() {
        return "MultipleLogger" + Arrays.toString(loggers.toArray());
    }
}
