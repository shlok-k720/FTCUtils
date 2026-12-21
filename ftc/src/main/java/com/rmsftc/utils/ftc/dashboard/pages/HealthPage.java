package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.Clock;
import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;
import com.rmsftc.utils.health.CheckResult;
import com.rmsftc.utils.health.HealthFault;
import com.rmsftc.utils.health.HealthSystem;
import com.rmsftc.utils.health.MonitorReading;
import com.rmsftc.utils.health.PreflightReport;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The robot health page: overall status and readiness, the last
 * preflight report check by check, active faults (with acknowledge),
 * and the latest monitor readings, refreshed once a second.
 *
 * <pre>
 * HealthSystem health = HealthSystem.shared();
 * health.preflight().add(HealthChecks.batteryVoltage(() -&gt; voltage.getVoltage()));
 * health.monitors().add(new LoopMonitor("loop", 25, 50));
 * dashboard.addPage(new HealthPage());        // shows HealthSystem.shared()
 * // or, for an isolated system:
 * dashboard.addPage(new HealthPage(health));
 * </pre>
 *
 * <p>This page lives in the {@code ftc} module because the dashboard
 * {@link Page} type does; the health model itself
 * ({@code com.rmsftc.utils.health}) is pure JVM and never depends
 * back on {@code ftc}.
 *
 * <p>API:
 * <ul>
 *   <li>{@code GET /api/page/health/data} — overall status/readiness,
 *       preflight results, active faults, monitor readings</li>
 *   <li>{@code POST /api/page/health/run} — run the preflight
 *       checklist now (checks must be passive; see
 *       {@code HealthCheck}) and return the fresh data</li>
 *   <li>{@code POST /api/page/health/acknowledge?code=<code>} —
 *       acknowledge one active fault</li>
 *   <li>{@code POST /api/page/health/acknowledge-all} — acknowledge
 *       every active fault</li>
 * </ul>
 *
 * <p>There is deliberately no "clear faults" button: a fault clears
 * when the condition that raised it resolves (or preflight passes
 * again), not because someone clicked it away. Acknowledging is the
 * human action — "seen, handling it" — and it only downgrades the
 * fault's contribution to the overall status.
 *
 * <p>No authentication beyond the dashboard's own (none by default):
 * pit/practice use on a trusted network, like the rest of
 * UtilDashboard. Anyone who can reach the page can run preflight
 * and acknowledge faults.
 */
public class HealthPage extends Page {
    private final HealthSystem health;

    /** A page showing {@link HealthSystem#shared()}. */
    public HealthPage() {
        this(HealthSystem.shared());
    }

    /** A page showing one specific health system. */
    public HealthPage(HealthSystem health) {
        this.health = Objects.requireNonNull(health, "health");
    }

    /** The health system this page displays. */
    public HealthSystem getHealthSystem() {
        return health;
    }

    @Override public String id() { return "health"; }
    @Override public String title() { return "Health"; }
    @Override public String description() {
        return "Preflight checks, active faults, and live monitors.";
    }
    @Override public int order() { return 30; }

    @Override public Response onApi(Request request) {
        String route = route(request);
        boolean post = "POST".equalsIgnoreCase(request.method());
        if (route.isEmpty() || "data".equals(route)) {
            return Response.json(dataJson());
        }
        if ("run".equals(route) && post) {
            health.runPreflight();
            return Response.json(dataJson());
        }
        if ("acknowledge".equals(route) && post) {
            String code = request.param("code", "");
            if (code.isEmpty()) {
                return Response.json(400, Json.obj()
                        .put("error", "missing code parameter").build());
            }
            boolean changed = health.faults().acknowledge(code);
            return Response.json(Json.obj()
                    .put("ok", true)
                    .put("acknowledged", changed)
                    .putRaw("data", dataJson())
                    .build());
        }
        if ("acknowledge-all".equals(route) && post) {
            int changed = health.faults().acknowledgeAll();
            return Response.json(Json.obj()
                    .put("ok", true)
                    .put("acknowledged", changed)
                    .putRaw("data", dataJson())
                    .build());
        }
        return Response.notFound();
    }

    /** The {@code data} payload: the whole health picture as JSON. */
    public String dataJson() {
        PreflightReport report = health.preflight().getLastReport();
        long nowNanos = Clock.getInstance().nowNanos();

        List<String> checkJson = new ArrayList<>();
        if (report != null) {
            for (CheckResult result : report.getResults()) {
                checkJson.add(Json.obj()
                        .put("name", result.getName())
                        .put("category", result.getCategory())
                        .put("status", result.getStatus().name())
                        .put("message", result.getMessage())
                        .put("required", result.isRequired())
                        .put("durationMs", result.getDurationMillis())
                        .build());
            }
        }
        String preflightJson = Json.obj()
                .put("ran", report != null)
                .put("overall", report == null ? "UNKNOWN"
                        : report.getOverallStatus().name())
                .put("ready", report != null && report.isReady())
                .put("summary", report == null ? "Preflight: not run yet"
                        : report.summary())
                .putRaw("results", "[" + join(checkJson) + "]")
                .build();

        List<String> faultJson = new ArrayList<>();
        for (HealthFault fault : health.faults().activeFaults()) {
            faultJson.add(Json.obj()
                    .put("code", fault.getCode())
                    .put("severity", fault.getSeverity().name())
                    .put("source", fault.getSource())
                    .put("description", fault.getDescription())
                    .put("detail", fault.getDetail())
                    .put("count", fault.getCount())
                    .put("acknowledged", fault.isAcknowledged())
                    .put("activeSeconds", fault.activeSeconds(nowNanos))
                    .build());
        }
        String faultsJson = Json.obj()
                .put("summary", health.faults().summary())
                .put("activeCount", health.faults().activeCount())
                .putRaw("active", "[" + join(faultJson) + "]")
                .build();

        List<String> readingJson = new ArrayList<>();
        for (MonitorReading reading : health.monitors().getReadings()) {
            readingJson.add(Json.obj()
                    .put("name", reading.getName())
                    .put("category", reading.getCategory())
                    .put("status", reading.getStatus().name())
                    .put("value", reading.hasValue() ? reading.getValue() : null)
                    .put("unit", reading.getUnit())
                    .put("message", reading.getMessage())
                    .put("line", reading.line())
                    .build());
        }
        String monitorsJson = Json.obj()
                .put("overall", health.monitors().overallStatus().name())
                .put("summary", health.monitors().summary())
                .put("registered", health.monitors().size())
                .putRaw("readings", "[" + join(readingJson) + "]")
                .build();

        return Json.obj()
                .put("overall", health.overallStatus().name())
                .put("ready", health.isReady())
                .put("summary", health.summary())
                .putRaw("preflight", preflightJson)
                .putRaw("faults", faultsJson)
                .putRaw("monitors", monitorsJson)
                .build();
    }

    private static String join(List<String> parts) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(parts.get(i));
        }
        return out.toString();
    }

    @Override public String html() {
        return "<div class=\"card\" id=\"health-card\">"
                + "<div class=\"toolbar\"><strong>Robot health</strong>"
                + "<span class=\"spacer\"></span>"
                + "<button type=\"button\" class=\"btn btn-sm\" "
                + "id=\"health-run\">Run preflight</button>"
                + "<button type=\"button\" class=\"btn btn-sm\" "
                + "id=\"health-ack-all\">Acknowledge all faults</button></div>"
                + "<p id=\"health-overall\"><strong>Loading…</strong></p>"
                + "<h4>Preflight</h4>"
                + "<p class=\"muted\" id=\"health-preflight-summary\"></p>"
                + "<div id=\"health-checks\"></div>"
                + "<h4>Active faults</h4>"
                + "<p class=\"muted\" id=\"health-faults-summary\"></p>"
                + "<div id=\"health-faults\"></div>"
                + "<h4>Monitors</h4>"
                + "<p class=\"muted\" id=\"health-monitors-summary\"></p>"
                + "<div id=\"health-monitors\"></div>"
                + "<p class=\"muted\">Faults clear when the condition that "
                + "raised them resolves; acknowledging only marks them seen. "
                + "Preflight checks must be passive (read-only).</p>"
                + "</div>"
                + "<script>(function(){"
                + "var base=(typeof panelBase==='function')"
                + "?panelBase('health'):'/api/page/health';"
                + "function el(id){return document.getElementById(id);}"
                + "function call(path,method){"
                + "return fetch(base+path,{method:method||'GET'})"
                + ".then(function(r){return r.json();});}"
                // All server text goes through textContent, never
                // innerHTML: fault details and check messages are
                // robot-supplied strings, not markup.
                + "function table(headers,rows){"
                + "var t=document.createElement('table');"
                + "var head=document.createElement('tr');"
                + "headers.forEach(function(h){var th=document.createElement('th');"
                + "th.textContent=h;head.appendChild(th);});"
                + "t.appendChild(head);"
                + "rows.forEach(function(cells){var tr=document.createElement('tr');"
                + "cells.forEach(function(cell){var td=document.createElement('td');"
                + "if(cell&&cell.nodeType){td.appendChild(cell);}"
                + "else{td.textContent=cell==null?'':String(cell);}"
                + "tr.appendChild(td);});t.appendChild(tr);});"
                + "return t;}"
                + "function ackButton(code){"
                + "var b=document.createElement('button');"
                + "b.type='button';b.className='btn btn-sm';"
                + "b.textContent='Acknowledge';"
                + "b.addEventListener('click',function(){"
                + "call('/acknowledge?code='+encodeURIComponent(code),'POST')"
                + ".then(function(d){show(d.data||d);});});"
                + "return b;}"
                + "function show(d){if(!d)return;"
                + "if(d.error){el('health-overall').textContent='Error: '+d.error;return;}"
                + "el('health-overall').textContent=d.summary;"
                + "el('health-preflight-summary').textContent=d.preflight.summary;"
                + "var checks=el('health-checks');checks.innerHTML='';"
                + "if(d.preflight.results.length){"
                + "checks.appendChild(table(['Status','Check','Category','Detail','ms'],"
                + "d.preflight.results.map(function(r){return [r.status,"
                + "r.name+(r.required?'':' (optional)'),r.category,r.message,"
                + "Number(r.durationMs).toFixed(1)];})));}"
                + "el('health-faults-summary').textContent=d.faults.summary;"
                + "var faults=el('health-faults');faults.innerHTML='';"
                + "if(d.faults.active.length){"
                + "faults.appendChild(table("
                + "['Severity','Fault','Source','Detail','Count','Active',''],"
                + "d.faults.active.map(function(f){return [f.severity,f.code,"
                + "f.source,f.detail||f.description||'',f.count,"
                + "Number(f.activeSeconds).toFixed(0)+'s',"
                + "f.acknowledged?'acknowledged':ackButton(f.code)];})));}"
                + "el('health-monitors-summary').textContent=d.monitors.summary;"
                + "var monitors=el('health-monitors');monitors.innerHTML='';"
                + "if(d.monitors.readings.length){"
                + "monitors.appendChild(table(['Status','Monitor','Value','Detail'],"
                + "d.monitors.readings.map(function(r){return [r.status,r.name,"
                + "r.value==null?'':Number(r.value).toFixed(2)"
                + "+(r.unit?' '+r.unit:''),r.message];})));}"
                + "}"
                + "function refresh(){call('/data').then(show)"
                + ".catch(function(e){"
                + "el('health-overall').textContent=''+e;});}"
                + "function on(id,fn){var b=el(id);if(b)b.addEventListener('click',fn);}"
                + "on('health-run',function(){call('/run','POST').then(show);});"
                + "on('health-ack-all',function(){"
                + "call('/acknowledge-all','POST')"
                + ".then(function(d){show(d.data||d);});});"
                + "refresh();setInterval(refresh,1000);"
                + "})();</script>";
    }

    /** Last path segment, lower-cased; "" for the page root. */
    private String route(Request request) {
        if (request == null || request.path() == null) return "";
        String path = request.path();
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        while (path.startsWith("/")) path = path.substring(1);
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        int slash = path.lastIndexOf('/');
        if (slash >= 0) path = path.substring(slash + 1);
        String route = path.toLowerCase(Locale.ROOT);
        return "health".equals(route) ? "" : route;
    }
}
