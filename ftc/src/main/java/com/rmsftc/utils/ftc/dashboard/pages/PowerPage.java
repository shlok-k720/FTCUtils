package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;
import com.rmsftc.utils.power.Allocation;
import com.rmsftc.utils.power.BrownoutDetector;
import com.rmsftc.utils.power.BrownoutEvent;
import com.rmsftc.utils.power.PowerSystem;
import com.rmsftc.utils.power.SectionStats;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The robot power page: battery voltage and brownout state (with
 * derate, min/mean, sag rate, episode history), the current
 * budget's last allocation consumer by consumer, and loop-profiler
 * section timings, refreshed once a second.
 *
 * <pre>
 * PowerSystem power = PowerSystem.shared();
 * power.setVoltageSupplier(() -&gt; voltage.getVoltage());
 * dashboard.addPage(new PowerPage());            // shows PowerSystem.shared()
 * dashboard.addPage(new LoopSchedulerPage());    // scheduler + loop timing
 * // or, for an isolated system:
 * dashboard.addPage(new PowerPage(power));
 * </pre>
 *
 * <p>This page lives in the {@code ftc} module because the
 * dashboard {@link Page} type does; the power model itself
 * ({@code com.rmsftc.utils.power}) is pure JVM and never depends
 * back on {@code ftc}.
 *
 * <p>API:
 * <ul>
 *   <li>{@code GET /api/page/power/data} — brownout, budget
 *       allocation, profiler sections</li>
 *   <li>{@code POST /api/page/power/reset-profiler} — clear
 *       profiler statistics (e.g. between auto and teleop)</li>
 *   <li>{@code POST /api/page/power/reset} — reset the whole power
 *       system (registrations and tuning stay)</li>
 * </ul>
 *
 * <p>There is deliberately no button to change thresholds, budgets,
 * or the derate from the browser: those are robot-code decisions,
 * and a stray click mid-match should not retune the robot.
 * Resetting statistics is the safe human action.
 *
 * <p>No authentication beyond the dashboard's own (none by
 * default): pit/practice use on a trusted network, like the rest
 * of UtilDashboard.
 */
public class PowerPage extends Page {
    private final PowerSystem power;

    /** A page showing {@link PowerSystem#shared()}. */
    public PowerPage() {
        this(PowerSystem.shared());
    }

    /** A page showing one specific power system. */
    public PowerPage(PowerSystem power) {
        this.power = Objects.requireNonNull(power, "power");
    }

    /** The power system this page displays. */
    public PowerSystem getPowerSystem() {
        return power;
    }

    @Override public String id() { return "power"; }
    @Override public String title() { return "Power"; }
    @Override public String description() {
        return "Brownout state, current budget allocation, and loop section timings.";
    }
    @Override public int order() { return 31; }

    @Override public Response onApi(Request request) {
        String route = route(request);
        boolean post = "POST".equalsIgnoreCase(request.method());
        if (route.isEmpty() || "data".equals(route)) {
            return Response.json(dataJson());
        }
        if ("reset-profiler".equals(route) && post) {
            power.profiler().reset();
            return Response.json(dataJson());
        }
        if ("reset".equals(route) && post) {
            power.reset();
            return Response.json(dataJson());
        }
        return Response.notFound();
    }

    /** The {@code data} payload: the whole power picture as JSON. */
    public String dataJson() {
        BrownoutDetector brownout = power.brownout();
        List<String> eventJson = new ArrayList<>();
        for (BrownoutEvent event : brownout.getHistory()) {
            eventJson.add(Json.obj()
                    .put("from", event.getFromState().name())
                    .put("to", event.getToState().name())
                    .put("voltage", event.getVoltage())
                    .put("smoothedVoltage", event.getSmoothedVoltage())
                    .put("line", event.line())
                    .build());
        }
        String brownoutJson = Json.obj()
                .put("state", brownout.getState().name())
                .put("summary", brownout.summary())
                .put("voltage", finiteOrNull(brownout.getVoltage()))
                .put("smoothedVoltage",
                        finiteOrNull(brownout.getSmoothedVoltage()))
                .put("minVoltage", finiteOrNull(brownout.getMinVoltage()))
                .put("maxVoltage", finiteOrNull(brownout.getMaxVoltage()))
                .put("meanVoltage", finiteOrNull(brownout.getMeanVoltage()))
                .put("derateFactor", brownout.derateFactor())
                .put("warnVoltage", brownout.getConfig().getWarnVoltage())
                .put("criticalVoltage",
                        brownout.getConfig().getCriticalVoltage())
                .put("sagRateVoltsPerSecond",
                        brownout.getSagRateVoltsPerSecond())
                .put("maxSagRateVoltsPerSecond",
                        brownout.getMaxSagRateVoltsPerSecond())
                .put("episodes", brownout.getBrownoutEpisodeCount())
                .put("transitions", brownout.getTransitionCount())
                .put("invalidSamples", brownout.getInvalidSampleCount())
                .putRaw("history", "[" + join(eventJson) + "]")
                .build();

        Allocation allocation = power.budget().getLastAllocation();
        List<String> entryJson = new ArrayList<>();
        for (Allocation.Entry entry : allocation.getEntries()) {
            entryJson.add(Json.obj()
                    .put("name", entry.getName())
                    .put("priority", entry.getPriority().name())
                    .put("requestedAmps", entry.getRequestedAmps())
                    .put("grantedAmps", entry.getGrantedAmps())
                    .put("scale", entry.getScale())
                    .put("shed", entry.isShed())
                    .build());
        }
        String budgetJson = Json.obj()
                .put("summary", allocation.summary())
                .put("budgetAmps", power.budget().getBudgetAmps())
                .put("reserveAmps", power.budget().getReserveAmps())
                .put("effectiveBudgetAmps",
                        allocation.getEffectiveBudgetAmps())
                .put("derateFactor", allocation.getDerateFactor())
                .put("autoDerate", power.isAutoDerate())
                .put("totalRequestedAmps",
                        allocation.getTotalRequestedAmps())
                .put("totalGrantedAmps", allocation.getTotalGrantedAmps())
                .put("overBudget", allocation.isOverBudget())
                .put("overBudgetCount", power.budget().getOverBudgetCount())
                .put("peakRequestedAmps",
                        power.budget().getPeakRequestedAmps())
                .putRaw("entries", "[" + join(entryJson) + "]")
                .build();

        List<String> sectionJson = new ArrayList<>();
        for (SectionStats section : power.profiler().snapshot()) {
            sectionJson.add(sectionJson(section));
        }
        String profilerJson = Json.obj()
                .put("summary", power.profiler().summary())
                .put("loopHz", power.profiler().getLoopHz())
                .put("loopBudgetMillis",
                        power.profiler().getLoopBudgetMillis())
                .put("overruns", power.profiler().getOverrunCount())
                .putRaw("loop", sectionJson(power.profiler().getLoopStats()))
                .putRaw("sections", "[" + join(sectionJson) + "]")
                .build();

        return Json.obj()
                .put("summary", power.summary())
                .putRaw("brownout", brownoutJson)
                .putRaw("budget", budgetJson)
                .putRaw("profiler", profilerJson)
                .build();
    }

    static String sectionJson(SectionStats section) {
        return Json.obj()
                .put("name", section.getName())
                .put("count", section.getCount())
                .put("meanMillis", section.getMeanMillis())
                .put("p50Millis", section.getP50Millis())
                .put("p95Millis", section.getP95Millis())
                .put("p99Millis", section.getP99Millis())
                .put("maxMillis", section.getMaxMillis())
                .put("lastMillis", section.getLastMillis())
                .put("line", section.line())
                .build();
    }

    static Object finiteOrNull(double value) {
        return Double.isFinite(value) ? value : null;
    }

    static String join(List<String> parts) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(parts.get(i));
        }
        return out.toString();
    }

    /** Last path segment, lower-cased; "" for the page root. */
    static String route(Request request, String pageId) {
        if (request == null || request.path() == null) return "";
        String path = request.path();
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        while (path.startsWith("/")) path = path.substring(1);
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        int slash = path.lastIndexOf('/');
        if (slash >= 0) path = path.substring(slash + 1);
        String route = path.toLowerCase(Locale.ROOT);
        return pageId.equals(route) ? "" : route;
    }

    private String route(Request request) {
        return route(request, "power");
    }

    @Override public String html() {
        return "<div class=\"card\" id=\"power-card\">"
                + "<div class=\"toolbar\"><strong>Robot power</strong>"
                + "<span class=\"spacer\"></span>"
                + "<button type=\"button\" class=\"btn btn-sm\" "
                + "id=\"power-reset-profiler\">Reset profiler</button>"
                + "<button type=\"button\" class=\"btn btn-sm\" "
                + "id=\"power-reset\">Reset power stats</button></div>"
                + "<p id=\"power-brownout\"><strong>Loading…</strong></p>"
                + "<h4>Current budget</h4>"
                + "<p class=\"muted\" id=\"power-budget-summary\"></p>"
                + "<div id=\"power-budget\"></div>"
                + "<h4>Loop profiler</h4>"
                + "<p class=\"muted\" id=\"power-profiler-summary\"></p>"
                + "<div id=\"power-sections\"></div>"
                + "<h4>Brownout history</h4>"
                + "<div id=\"power-history\"></div>"
                + "<p class=\"muted\">Thresholds, budgets, and derates "
                + "are set in robot code; this page only displays them "
                + "and resets statistics.</p>"
                + "</div>"
                + "<script>(function(){"
                + "var base=(typeof panelBase==='function')"
                + "?panelBase('power'):'/api/page/power';"
                + "function el(id){return document.getElementById(id);}"
                + "function call(path,method){"
                + "return fetch(base+path,{method:method||'GET'})"
                + ".then(function(r){return r.json();});}"
                // All server text goes through textContent, never
                // innerHTML: consumer/section names are
                // robot-supplied strings, not markup.
                + "function table(headers,rows){"
                + "var t=document.createElement('table');"
                + "var head=document.createElement('tr');"
                + "headers.forEach(function(h){var th=document.createElement('th');"
                + "th.textContent=h;head.appendChild(th);});"
                + "t.appendChild(head);"
                + "rows.forEach(function(cells){var tr=document.createElement('tr');"
                + "cells.forEach(function(cell){var td=document.createElement('td');"
                + "td.textContent=cell==null?'':String(cell);"
                + "tr.appendChild(td);});t.appendChild(tr);});"
                + "return t;}"
                + "function fmt(v,d){return v==null?'':Number(v).toFixed(d);}"
                + "function show(d){if(!d)return;"
                + "if(d.error){el('power-brownout').textContent='Error: '+d.error;return;}"
                + "el('power-brownout').textContent=d.brownout.summary;"
                + "el('power-budget-summary').textContent=d.budget.summary;"
                + "var budget=el('power-budget');budget.innerHTML='';"
                + "if(d.budget.entries.length){"
                + "budget.appendChild(table("
                + "['Consumer','Priority','Requested A','Granted A','Scale'],"
                + "d.budget.entries.map(function(e){return [e.name"
                + "+(e.shed?' (shed)':''),e.priority,fmt(e.requestedAmps,2),"
                + "fmt(e.grantedAmps,2),fmt(e.scale,2)];})));}"
                + "el('power-profiler-summary').textContent=d.profiler.summary;"
                + "var sections=el('power-sections');sections.innerHTML='';"
                + "if(d.profiler.sections.length){"
                + "sections.appendChild(table("
                + "['Section','Mean ms','p95 ms','Max ms','Last ms','n'],"
                + "d.profiler.sections.map(function(s){return [s.name,"
                + "fmt(s.meanMillis,2),fmt(s.p95Millis,2),fmt(s.maxMillis,2),"
                + "fmt(s.lastMillis,2),s.count];})));}"
                + "var history=el('power-history');history.innerHTML='';"
                + "if(d.brownout.history.length){"
                + "history.appendChild(table(['Transition','Voltage'],"
                + "d.brownout.history.slice().reverse().map(function(e){"
                + "return [e.from+' -> '+e.to,fmt(e.voltage,2)+'V'];})));}"
                + "}"
                + "function refresh(){call('/data').then(show)"
                + ".catch(function(e){"
                + "el('power-brownout').textContent=''+e;});}"
                + "function on(id,fn){var b=el(id);if(b)b.addEventListener('click',fn);}"
                + "on('power-reset-profiler',function(){"
                + "call('/reset-profiler','POST').then(show);});"
                + "on('power-reset',function(){"
                + "call('/reset','POST').then(show);});"
                + "refresh();setInterval(refresh,1000);"
                + "})();</script>";
    }
}
