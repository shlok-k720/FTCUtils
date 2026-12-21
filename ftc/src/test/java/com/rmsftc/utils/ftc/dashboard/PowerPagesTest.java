package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.ftc.dashboard.pages.LoopSchedulerPage;
import com.rmsftc.utils.ftc.dashboard.pages.PowerPage;
import com.rmsftc.utils.logger.Logger;
import com.rmsftc.utils.power.BrownoutConfig;
import com.rmsftc.utils.power.CurrentConsumer;
import com.rmsftc.utils.power.CurrentPriority;
import com.rmsftc.utils.power.PowerSystem;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Power and Loop Scheduler pages over an isolated
 * {@link PowerSystem}: data JSON shape, reset/enable/disable
 * actions, and the HTML fragment contract (ids the script binds,
 * panelBase routing like the other pages).
 */
class PowerPagesTest {

    @AfterEach
    void tearDown() {
        Logger.reset();
        PowerSystem.resetShared();
    }

    private static Request request(String method, String path) {
        return new Request(method, path,
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(), "");
    }

    private static Request request(String method, String path,
                                   String param, String value) {
        Map<String, String> query = new HashMap<>();
        query.put(param, value);
        return new Request(method, path, query,
                Collections.<String, String>emptyMap(), "");
    }

    private static PowerSystem system(AtomicReference<Double> voltage,
                                      AtomicInteger reads) {
        BrownoutConfig config = BrownoutConfig.builder()
                .confirmSamples(1)
                .recoverySamples(1)
                .smoothingAlpha(1.0)
                .build();
        PowerSystem power = new PowerSystem(null, config, 20.0);
        power.setVoltageSupplier(voltage::get);
        power.budget().register(CurrentConsumer.of(
                "drive", CurrentPriority.CRITICAL, 12.0));
        power.budget().register(CurrentConsumer.of(
                "leds", CurrentPriority.SHEDDABLE));
        power.scheduler().read("bulk-read", 1, reads::incrementAndGet);
        power.scheduler().write("servos", 2, () -> { });
        power.profiler().setLoopBudgetMillis(20);
        return power;
    }

    @Test
    void pageIdentities() {
        PowerSystem power = system(
                new AtomicReference<>(13.0), new AtomicInteger());
        PowerPage page = new PowerPage(power);
        assertEquals("power", page.id());
        assertEquals("Power", page.title());
        assertFalse(page.description().isEmpty());
        assertTrue(page.html().contains("power-reset-profiler"));
        assertTrue(page.html().contains("panelBase('power')"));
        // Server text is rendered via textContent, never innerHTML.
        assertTrue(page.html().contains("textContent"));

        LoopSchedulerPage schedulerPage = new LoopSchedulerPage(power);
        assertEquals("loop-scheduler", schedulerPage.id());
        assertEquals("Loop Scheduler", schedulerPage.title());
        assertFalse(schedulerPage.description().isEmpty());
        assertTrue(schedulerPage.html().contains("loop-scheduler-reset"));
        assertTrue(schedulerPage.html()
                .contains("panelBase('loop-scheduler')"));
        assertTrue(schedulerPage.html().contains("textContent"));
    }

    @Test
    void powerDataShowsBrownoutBudgetAndSections() {
        AtomicReference<Double> voltage = new AtomicReference<>(13.0);
        PowerSystem power = system(voltage, new AtomicInteger());
        power.loop();
        power.budget().request("drive", 18).request("leds", 2).allocate();
        power.profiler().recordMillis("vision", 6.0);

        String json = new PowerPage(power).dataJson();
        assertTrue(json.contains("\"state\":\"NORMAL\""), json);
        assertTrue(json.contains("\"voltage\":13"), json);
        assertTrue(json.contains("\"name\":\"drive\""), json);
        assertTrue(json.contains("\"priority\":\"CRITICAL\""), json);
        assertTrue(json.contains("\"name\":\"vision\""), json);
        assertTrue(json.contains("\"overBudget\":false"), json);

        voltage.set(10.0); // CRITICAL: derate 0.45 of 20A = 9A
        power.loop();
        power.budget().allocate();
        json = new PowerPage(power).dataJson();
        assertTrue(json.contains("\"state\":\"CRITICAL\""), json);
        assertTrue(json.contains("\"derateFactor\":0.45"), json);
        assertTrue(json.contains("\"overBudget\":true"), json);
        assertTrue(json.contains("\"shed\":true"), json);
        assertTrue(json.contains("\"to\":\"CRITICAL\""), json);
    }

    @Test
    void powerResetActions() {
        PowerSystem power = system(
                new AtomicReference<>(10.0), new AtomicInteger());
        power.loop();
        power.profiler().recordMillis("vision", 6.0);
        PowerPage page = new PowerPage(power);

        Response response = page.onApi(request("POST", "/reset-profiler"));
        assertEquals(200, response.status());
        assertFalse(response.body().contains("\"name\":\"vision\""),
                response.body());
        // Brownout history survives a profiler reset.
        assertTrue(response.body().contains("\"state\":\"CRITICAL\""),
                response.body());

        response = page.onApi(request("POST", "/reset"));
        assertEquals(200, response.status());
        assertTrue(response.body().contains("\"state\":\"NORMAL\""),
                response.body());
        // Registrations stay.
        assertTrue(power.budget().isRegistered("drive"));
        assertTrue(power.scheduler().isRegistered("bulk-read"));

        assertEquals(404, page.onApi(request("GET", "/reset")).status());
        assertEquals(404, page.onApi(request("GET", "/bogus")).status());
    }

    @Test
    void schedulerDataShowsTasksAndLoop() {
        AtomicInteger reads = new AtomicInteger();
        PowerSystem power = system(new AtomicReference<>(13.0), reads);
        power.loop();
        power.loop();

        String json = new LoopSchedulerPage(power).dataJson();
        assertTrue(json.contains("\"name\":\"bulk-read\""), json);
        assertTrue(json.contains("\"kind\":\"READ\""), json);
        assertTrue(json.contains("\"name\":\"servos\""), json);
        assertTrue(json.contains("\"kind\":\"WRITE\""), json);
        assertTrue(json.contains("\"runs\":2"), json);
        assertTrue(json.contains("\"totalRuns\":3"), json);
        assertTrue(json.contains("\"loopIndex\":2"), json);
    }

    @Test
    void schedulerEnableDisableActions() {
        AtomicInteger reads = new AtomicInteger();
        PowerSystem power = system(new AtomicReference<>(13.0), reads);
        LoopSchedulerPage page = new LoopSchedulerPage(power);

        Response response = page.onApi(
                request("POST", "/disable", "name", "bulk-read"));
        assertEquals(200, response.status());
        assertTrue(response.body().contains("\"enabled\":false"),
                response.body());
        power.loop();
        assertEquals(0, reads.get());

        response = page.onApi(
                request("POST", "/enable", "name", "bulk-read"));
        assertEquals(200, response.status());
        power.loop();
        assertEquals(1, reads.get());

        assertEquals(400, page.onApi(request("POST", "/disable")).status());
        assertEquals(404, page.onApi(
                request("POST", "/disable", "name", "nope")).status());
        assertEquals(404, page.onApi(request("GET", "/disable")).status());
    }

    @Test
    void schedulerResetAction() {
        PowerSystem power = system(
                new AtomicReference<>(13.0), new AtomicInteger());
        power.loop();
        LoopSchedulerPage page = new LoopSchedulerPage(power);
        Response response = page.onApi(request("POST", "/reset"));
        assertEquals(200, response.status());
        assertTrue(response.body().contains("\"totalRuns\":0"),
                response.body());
        assertTrue(power.scheduler().isRegistered("bulk-read"));
        assertEquals(404, page.onApi(request("GET", "/bogus")).status());
    }

    @Test
    void defaultPagesShowSharedSystem() {
        PowerSystem shared = system(
                new AtomicReference<>(13.0), new AtomicInteger());
        PowerSystem.setShared(shared);
        assertSame(shared, new PowerPage().getPowerSystem());
        assertSame(shared, new LoopSchedulerPage().getPowerSystem());
    }
}
