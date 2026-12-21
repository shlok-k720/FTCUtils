package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.ftc.dashboard.pages.HealthPage;
import com.rmsftc.utils.health.FaultSeverity;
import com.rmsftc.utils.health.HealthChecks;
import com.rmsftc.utils.health.HealthSystem;
import com.rmsftc.utils.health.Monitors;
import com.rmsftc.utils.logger.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Health page over an isolated {@link HealthSystem}: data JSON
 * shape, run/acknowledge actions, and the HTML fragment contract
 * (ids the script binds, panelBase routing like the other pages).
 */
class HealthPageTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
        HealthSystem.resetShared();
    }

    private static Request request(String method, String path) {
        return new Request(method, path,
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(), "");
    }

    private static HealthSystem system(AtomicBoolean cameraOk) {
        HealthSystem health = new HealthSystem(null, false);
        health.preflight()
                .add(HealthChecks.batteryVoltage(() -> 12.6))
                .add(HealthChecks.booleanCheck("camera", cameraOk::get,
                        "connected", "not connected"));
        health.monitors()
                .add(Monitors.batteryVoltage(() -> 12.6));
        return health;
    }

    @Test
    void pageIdentity() {
        HealthPage page = new HealthPage(system(new AtomicBoolean(true)));
        assertEquals("health", page.id());
        assertEquals("Health", page.title());
        assertFalse(page.description().isEmpty());
        assertTrue(page.html().contains("health-run"));
        assertTrue(page.html().contains("panelBase('health')"));
        // Server text is rendered via textContent, never innerHTML.
        assertTrue(page.html().contains("textContent"));
    }

    @Test
    void dataBeforeAnyRunIsUnknownNotReady() {
        HealthPage page = new HealthPage(system(new AtomicBoolean(true)));
        Response response = page.onApi(request("GET", "/data"));
        assertEquals(200, response.status());
        String json = response.body();
        assertTrue(json.contains("\"overall\":\"UNKNOWN\""), json);
        assertTrue(json.contains("\"ready\":false"), json);
        assertTrue(json.contains("\"ran\":false"), json);
    }

    @Test
    void runActionRunsPreflightAndReturnsFreshData() {
        AtomicBoolean cameraOk = new AtomicBoolean(false);
        HealthSystem health = system(cameraOk);
        HealthPage page = new HealthPage(health);

        Response response = page.onApi(request("POST", "/run"));
        assertEquals(200, response.status());
        String json = response.body();
        assertTrue(json.contains("\"ran\":true"), json);
        assertTrue(json.contains("\"name\":\"camera\""), json);
        assertTrue(json.contains("\"status\":\"FAIL\""), json);
        assertTrue(json.contains("\"ready\":false"), json);
        // The failure raised its preflight fault, visible in the data.
        assertTrue(json.contains("\"code\":\"preflight:camera\""), json);
        assertTrue(json.contains("\"severity\":\"CRITICAL\""), json);

        cameraOk.set(true);
        json = page.onApi(request("POST", "/run")).body();
        assertTrue(json.contains("\"ready\":true"), json);
        assertTrue(json.contains("\"activeCount\":0"), json);
    }

    @Test
    void acknowledgeActions() {
        HealthSystem health = system(new AtomicBoolean(true));
        health.faults().raiseCritical("shooter-jam", "stuck");
        HealthPage page = new HealthPage(health);

        Response ack = page.onApi(request("POST", "/acknowledge?code=shooter-jam"));
        // Query strings are stripped from path by the server; the
        // param arrives via the query map in production. Here the
        // route still resolves and the missing code is a 400.
        assertEquals(400, ack.status());

        java.util.Map<String, String> query = new java.util.HashMap<>();
        query.put("code", "shooter-jam");
        ack = page.onApi(new Request("POST", "/acknowledge", query,
                Collections.<String, String>emptyMap(), ""));
        assertEquals(200, ack.status());
        assertTrue(ack.body().contains("\"acknowledged\":true"), ack.body());
        assertTrue(health.faults().getFault("shooter-jam").isAcknowledged());

        health.faults().raiseWarning("camera-lost", "no frames");
        Response ackAll = page.onApi(request("POST", "/acknowledge-all"));
        assertEquals(200, ackAll.status());
        assertTrue(ackAll.body().contains("\"acknowledged\":1"), ackAll.body());
    }

    @Test
    void unknownRoutesAndGetActionsAreNotFound() {
        HealthPage page = new HealthPage(system(new AtomicBoolean(true)));
        assertEquals(404, page.onApi(request("GET", "/bogus")).status());
        assertEquals(404, page.onApi(request("GET", "/run")).status());
        assertEquals(404, page.onApi(request("GET", "/acknowledge-all")).status());
    }

    @Test
    void monitorReadingsAppearInData() {
        HealthSystem health = system(new AtomicBoolean(true));
        health.runPreflight();
        health.updateMonitors();
        String json = new HealthPage(health).dataJson();
        assertTrue(json.contains("\"overall\":\"PASS\""), json);
        assertTrue(json.contains("\"name\":\"battery\""), json);
        assertTrue(json.contains("\"value\":12.6"), json);
        assertTrue(json.contains("\"unit\":\"V\""), json);
    }

    @Test
    void defaultPageShowsSharedSystem() {
        HealthSystem shared = system(new AtomicBoolean(true));
        HealthSystem.setShared(shared);
        HealthPage page = new HealthPage();
        assertEquals(shared, page.getHealthSystem());
        shared.faults().raise("note", FaultSeverity.INFO, "hi");
        assertTrue(page.dataJson().contains("\"code\":\"note\""), page.dataJson());
    }
}
