package com.rmsftc.utils.ftc.dashboard;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JsonStrictTest {
    @Test void nonAsciiDigitsInvalid() {
        assertFalse(Json.isValidJson("{\"a\":\u0661}")); // Arabic-Indic 1
        assertFalse(Json.isValidJson("{\"a\":1\u0661}"));
        assertFalse(Json.isValidJson("\"\\u0661g\"".replace("0661","00G1")));
        assertTrue(Json.isValidJson("{\"a\":1.5e3}"));
    }
    @Test void parseFlatMalformedNoManufacture() {
        assertTrue(Json.parseFlat("{\"a\":truely}").isEmpty());
        assertTrue(Json.parseFlat("{\"a\":}").isEmpty());
        assertTrue(Json.parseFlat("{\"a\":01x}").isEmpty());
        assertTrue(Json.parseFlat("{\"a\":\"unterminated}").isEmpty());
        assertTrue(Json.parseFlat("{\"a\":{bad}}").isEmpty());
        assertEquals("1", Json.parseFlat("{\"a\":1,\"b\":bad}").get("a"));
        assertNull(Json.parseFlat("{\"a\":1,\"b\":bad}").get("b"));
        assertEquals("x", Json.parseFlat("{\"a\":\"x\"}").get("a"));
    }
}
