package com.rmsftc.utils.telemetry;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TelemetryLoggersTest {

    @Test
    void stringLoggerCollects() {
        StringTelemetryLogger logger = new StringTelemetryLogger();
        logger.log("one");
        logger.log("two");
        assertEquals(Arrays.asList("one", "two"), logger.getLines());
        assertEquals("one\ntwo", logger.toString());
        logger.clear();
        assertEquals(0, logger.getLines().size());
    }

    @Test
    void multipleLoggerFansOut() {
        StringTelemetryLogger a = new StringTelemetryLogger();
        StringTelemetryLogger b = new StringTelemetryLogger();
        MultipleTelemetryLogger both = new MultipleTelemetryLogger(a).add(b);
        both.log("hello");
        assertEquals(Arrays.asList("hello"), a.getLines());
        assertEquals(Arrays.asList("hello"), b.getLines());
    }

    @Test
    void multipleLoggerDeliversPastABrokenLoggerAndRethrows() {
        StringTelemetryLogger after = new StringTelemetryLogger();
        MultipleTelemetryLogger both = new MultipleTelemetryLogger(
                message -> { throw new RuntimeException("down"); }, after);
        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> both.log("hello"));
        assertEquals("down", thrown.getMessage());
        assertEquals(Arrays.asList("hello"), after.getLines());
    }
}
