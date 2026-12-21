package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.control.sysid.SysIdAnalyzer;
import com.rmsftc.utils.control.sysid.SysIdData;
import com.rmsftc.utils.control.sysid.SysIdDirection;
import com.rmsftc.utils.control.sysid.SysIdResult;
import com.rmsftc.utils.control.sysid.SysIdRunner;
import com.rmsftc.utils.control.sysid.SysIdTestType;
import com.rmsftc.utils.control.sysid.SysIdWarning;
import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Run SysId characterization from the browser: start quasistatic /
 * dynamic tests (either direction, or the full suite), watch live
 * status, abort, then fit the data and copy the resulting
 * kS/kV/kA constants as Java or Kotlin.
 *
 * <pre>
 * SysIdRunner runner = ActuatorSysIdMechanism.runner(liftMotor,
 *         SysIdConfig.builder().positionBounds(0, 3000).maxPower(0.6).build());
 * dashboard.addPage(new SysIdPage(runner));
 * // in the OpMode loop — the page cannot tick hardware itself:
 * runner.update(dtSeconds);
 * </pre>
 *
 * <p>Several mechanisms can share one page
 * ({@code new SysIdPage(mapOfNameToRunner)}); the page offers a
 * mechanism picker. Each runner still needs its {@code update(dt)}
 * called from a loop — the page shows a warning when no loop has
 * ticked the selected runner recently, because a started test does
 * nothing until then. All safety limits live in each runner's
 * {@code SysIdConfig}; the page only starts/aborts sequences and
 * fits logged data, on server threads.
 *
 * <p>API (all take {@code ?mechanism=<name>}, defaulting to the
 * first):
 * <ul>
 *   <li>{@code GET /api/page/sysid/data} — status, sample counts,
 *       last fit if any</li>
 *   <li>{@code POST /api/page/sysid/start?type=QUASISTATIC|DYNAMIC|ALL
 *       &direction=FORWARD|REVERSE|BOTH}</li>
 *   <li>{@code POST /api/page/sysid/abort}</li>
 *   <li>{@code POST /api/page/sysid/fit} — fit logged data
 *       ({@code ?gravity=constant|arm&angleScale=&angleOffset=} optional);
 *       answers gains, R&sup2;, RMSE, warnings, Java/Kotlin constants</li>
 *   <li>{@code GET /api/page/sysid/csv} — logged samples as CSV</li>
 *   <li>{@code POST /api/page/sysid/clear} — discard logged samples</li>
 * </ul>
 *
 * <p>No authentication beyond the dashboard's own (none by default):
 * pit/practice use on a trusted network, like the rest of
 * UtilDashboard. Anyone who can reach the page can drive the
 * mechanism within the runner's safety limits.
 */
public class SysIdPage extends Page {
    private final Map<String, SysIdRunner> runners;
    private final Map<String, SysIdResult> lastResults = new LinkedHashMap<>();

    /** A page for one runner, named "mechanism". */
    public SysIdPage(SysIdRunner runner) {
        this(singletonMap("mechanism", runner));
    }

    /** A page for one named runner. */
    public SysIdPage(String name, SysIdRunner runner) {
        this(singletonMap(name, runner));
    }

    /** A page for several named runners, with a picker. */
    public SysIdPage(Map<String, SysIdRunner> runners) {
        Objects.requireNonNull(runners, "runners");
        if (runners.isEmpty()) {
            throw new IllegalArgumentException("at least one runner is required");
        }
        this.runners = new LinkedHashMap<>();
        for (Map.Entry<String, SysIdRunner> entry : runners.entrySet()) {
            this.runners.put(Objects.requireNonNull(entry.getKey(), "mechanism name"),
                    Objects.requireNonNull(entry.getValue(), "runner"));
        }
    }

    private static Map<String, SysIdRunner> singletonMap(String name, SysIdRunner runner) {
        Map<String, SysIdRunner> map = new LinkedHashMap<>();
        map.put(Objects.requireNonNull(name, "name"),
                Objects.requireNonNull(runner, "runner"));
        return map;
    }

    @Override public String id() { return "sysid"; }
    @Override public String title() { return "SysId"; }
    @Override public String description() {
        return "Characterize a mechanism: run tests, fit kS/kV/kA, copy constants.";
    }
    @Override public int order() { return 50; }

    @Override public Response onApi(Request request) {
        String route = route(request);
        String mechanism = request.param("mechanism", firstName());
        SysIdRunner runner = runners.get(mechanism);
        if (runner == null) {
            return Response.json(400, Json.obj()
                    .put("error", "unknown mechanism: " + mechanism).build());
        }
        boolean post = "POST".equalsIgnoreCase(request.method());
        try {
            if (route.isEmpty() || "data".equals(route)) {
                return Response.json(dataJson(mechanism, runner));
            }
            if ("start".equals(route) && post) {
                start(runner, request.param("type", "ALL"),
                        request.param("direction", "BOTH"));
                return Response.json(dataJson(mechanism, runner));
            }
            if ("abort".equals(route) && post) {
                runner.abort();
                return Response.json(dataJson(mechanism, runner));
            }
            if ("fit".equals(route) && post) {
                SysIdResult result = fit(mechanism, runner, request);
                return Response.json(fitJson(mechanism, runner, result));
            }
            if ("csv".equals(route)) {
                return Response.text(runner.getData().toCsv())
                        .header("Content-Disposition",
                                "attachment; filename=\"sysid-" + mechanism + ".csv\"");
            }
            if ("clear".equals(route) && post) {
                runner.clearData();
                synchronized (lastResults) { lastResults.remove(mechanism); }
                return Response.json(dataJson(mechanism, runner));
            }
        } catch (IllegalArgumentException | IllegalStateException e) {
            return Response.json(400, Json.obj()
                    .put("error", String.valueOf(e.getMessage())).build());
        }
        return Response.notFound();
    }

    private void start(SysIdRunner runner, String type, String direction) {
        String t = type.toUpperCase(Locale.ROOT);
        String d = direction.toUpperCase(Locale.ROOT);
        if ("ALL".equals(t)) {
            runner.startAll();
        } else if ("BOTH".equals(d)) {
            if ("QUASISTATIC".equals(t)) runner.startQuasistatic();
            else if ("DYNAMIC".equals(t)) runner.startDynamic();
            else throw new IllegalArgumentException("unknown test type: " + type);
        } else {
            runner.start(SysIdTestType.valueOf(t), SysIdDirection.valueOf(d));
        }
    }

    private SysIdResult fit(String mechanism, SysIdRunner runner, Request request) {
        SysIdAnalyzer.Options.Builder options = SysIdAnalyzer.options()
                .nominalVoltage(runner.getConfig().getNominalVoltage());
        String gravity = request.param("gravity", "");
        if ("constant".equalsIgnoreCase(gravity)) {
            options.gravityConstant();
        } else if ("arm".equalsIgnoreCase(gravity)) {
            options.gravityArm(parseDouble(request.param("angleScale", "1"), 1.0),
                    parseDouble(request.param("angleOffset", "0"), 0.0));
        }
        SysIdResult result = runner.analyze(options.build());
        synchronized (lastResults) { lastResults.put(mechanism, result); }
        return result;
    }

    private static double parseDouble(String text, double fallback) {
        try {
            return Double.parseDouble(text);
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private String firstName() {
        return runners.keySet().iterator().next();
    }

    /** The {@code data} payload for one mechanism. */
    public String dataJson(String mechanism, SysIdRunner runner) {
        SysIdData data = runner.getData();
        Json.Builder json = Json.obj()
                .put("mechanism", mechanism)
                .putRaw("mechanisms", Json.array(new ArrayList<>(runners.keySet())))
                .put("state", runner.getState().name())
                .put("running", runner.isRunning())
                .put("currentTest", runner.getCurrentTestType() == null
                        ? null : runner.getCurrentTestType().name())
                .put("currentDirection", runner.getCurrentDirection() == null
                        ? null : runner.getCurrentDirection().name())
                .put("testElapsedSeconds", runner.getTestElapsedSeconds())
                .put("commandedPower", runner.getCommandedPower())
                .put("sampleCount", data.size())
                .put("quasistaticForward", data.filter(
                        SysIdTestType.QUASISTATIC, SysIdDirection.FORWARD).size())
                .put("quasistaticReverse", data.filter(
                        SysIdTestType.QUASISTATIC, SysIdDirection.REVERSE).size())
                .put("dynamicForward", data.filter(
                        SysIdTestType.DYNAMIC, SysIdDirection.FORWARD).size())
                .put("dynamicReverse", data.filter(
                        SysIdTestType.DYNAMIC, SysIdDirection.REVERSE).size())
                .put("abortReason", runner.getAbortReason() == null
                        ? null : runner.getAbortReason().name())
                .put("abortDetail", runner.getAbortDetail())
                .put("millisSinceLastTick", runner.millisSinceLastTick());
        SysIdResult last;
        synchronized (lastResults) { last = lastResults.get(mechanism); }
        if (last != null) {
            json.putRaw("fit", fitFields(last));
        }
        return json.build();
    }

    private String fitJson(String mechanism, SysIdRunner runner, SysIdResult result) {
        return Json.obj()
                .put("mechanism", mechanism)
                .putRaw("fit", fitFields(result))
                .build();
    }

    private String fitFields(SysIdResult result) {
        List<String> warnings = new ArrayList<>();
        for (SysIdWarning warning : result.getWarnings()) {
            warnings.add(warning.name());
        }
        return Json.obj()
                .put("kS", result.getKS())
                .put("kV", result.getKV())
                .put("kA", result.getKA())
                .put("kG", result.getKG())
                .put("gravityMode", result.getGravityMode().name())
                .put("rSquared", result.getRSquared())
                .put("rmse", result.getRmse())
                .put("sampleCount", result.getSampleCount())
                .put("excludedCount", result.getExcludedCount())
                .putRaw("warnings", Json.array(warnings))
                .put("summary", result.summary())
                .put("javaCode", result.toJavaCode())
                .put("kotlinCode", result.toKotlinCode())
                .build();
    }

    @Override public String html() {
        return "<div class=\"card\" id=\"sysid-card\">"
                + "<div class=\"toolbar\"><strong>SysId characterization</strong>"
                + "<span class=\"spacer\"></span>"
                + "<select id=\"sysid-mechanism\"></select></div>"
                + "<p class=\"muted\">Tests drive the mechanism open-loop within the "
                + "runner's safety limits (position bounds, power cap, timeouts, "
                + "stall abort). Start with room to travel in the test direction. "
                + "The OpMode loop must call <code>runner.update(dt)</code>.</p>"
                + "<div class=\"toolbar\">"
                + button("sysid-all", "Run full suite")
                + button("sysid-qs", "Quasistatic both ways")
                + button("sysid-dyn", "Dynamic both ways")
                + "</div><div class=\"toolbar\">"
                + button("sysid-qf", "Quasistatic forward")
                + button("sysid-qr", "Quasistatic reverse")
                + button("sysid-df", "Dynamic forward")
                + button("sysid-dr", "Dynamic reverse")
                + "</div><div class=\"toolbar\">"
                + button("sysid-abort", "Abort / stop")
                + button("sysid-fit", "Fit gains")
                + button("sysid-clear", "Clear data")
                + "<label class=\"muted\">Gravity "
                + "<select id=\"sysid-gravity\">"
                + "<option value=\"\">none</option>"
                + "<option value=\"constant\">constant (elevator)</option>"
                + "<option value=\"arm\">cosine (arm)</option>"
                + "</select></label></div>"
                + "<p id=\"sysid-status\" class=\"muted\">Loading…</p>"
                + "<div id=\"sysid-fit-result\"></div>"
                + "<label class=\"muted\">Java constants "
                + "<button type=\"button\" class=\"btn btn-sm\" "
                + "id=\"sysid-copy-java\">Copy</button></label>"
                + "<textarea id=\"sysid-java\" rows=\"8\" readonly "
                + "style=\"width:100%\"></textarea>"
                + "<label class=\"muted\">Kotlin constants "
                + "<button type=\"button\" class=\"btn btn-sm\" "
                + "id=\"sysid-copy-kotlin\">Copy</button></label>"
                + "<textarea id=\"sysid-kotlin\" rows=\"8\" readonly "
                + "style=\"width:100%\"></textarea>"
                + "</div>"
                + "<script>(function(){"
                + "var base=(typeof panelBase==='function')"
                + "?panelBase('sysid'):'/api/page/sysid';"
                + "function el(id){return document.getElementById(id);}"
                + "function mech(){var s=el('sysid-mechanism');"
                + "return s&&s.value?s.value:'';}"
                + "function call(path,method){"
                + "var sep=path.indexOf('?')>=0?'&':'?';"
                + "return fetch(base+path+sep+'mechanism='"
                + "+encodeURIComponent(mech()),{method:method||'GET'})"
                + ".then(function(r){return r.json();});}"
                + "function showFit(f){if(!f)return;"
                + "el('sysid-fit-result').textContent="
                + "'kS='+f.kS+' kV='+f.kV+' kA='+f.kA+' kG='+f.kG"
                + "+' R\\u00b2='+Number(f.rSquared).toFixed(4)"
                + "+' RMSE='+f.rmse"
                + "+(f.warnings&&f.warnings.length"
                + "?' warnings: '+f.warnings.join(', '):'');"
                + "el('sysid-java').value=f.javaCode||'';"
                + "el('sysid-kotlin').value=f.kotlinCode||'';}"
                + "function show(d){if(!d)return;"
                + "if(d.error){el('sysid-status').textContent='Error: '+d.error;return;}"
                + "var sel=el('sysid-mechanism');"
                + "if(sel&&d.mechanisms&&sel.options.length!==d.mechanisms.length){"
                + "sel.innerHTML='';d.mechanisms.forEach(function(m){"
                + "var o=document.createElement('option');o.value=m;o.textContent=m;"
                + "sel.appendChild(o);});sel.value=d.mechanism;}"
                + "var stale=d.millisSinceLastTick<0||d.millisSinceLastTick>1000;"
                + "el('sysid-status').textContent="
                + "d.mechanism+': '+d.state"
                + "+(d.currentTest?' '+d.currentTest+' '+d.currentDirection"
                + "+' '+Number(d.testElapsedSeconds).toFixed(1)+'s"
                + "+' power '+Number(d.commandedPower).toFixed(3):'')"
                + "+' samples '+d.sampleCount"
                + "+' (QS '+d.quasistaticForward+'/'+d.quasistaticReverse"
                + "+' DYN '+d.dynamicForward+'/'+d.dynamicReverse+')'"
                + "+(d.abortReason?' aborted: '+d.abortReason+' '+d.abortDetail:'')"
                + "+(stale?' — WARNING: no OpMode loop is ticking runner.update(dt)':'');"
                + "showFit(d.fit);}"
                + "function refresh(){call('/data').then(show)"
                + ".catch(function(e){el('sysid-status').textContent=''+e;});}"
                + "function start(type,dir){"
                + "call('/start?type='+type+'&direction='+dir,'POST').then(show);}"
                + "function on(id,fn){var b=el(id);if(b)b.addEventListener('click',fn);}"
                + "on('sysid-all',function(){start('ALL','BOTH');});"
                + "on('sysid-qs',function(){start('QUASISTATIC','BOTH');});"
                + "on('sysid-dyn',function(){start('DYNAMIC','BOTH');});"
                + "on('sysid-qf',function(){start('QUASISTATIC','FORWARD');});"
                + "on('sysid-qr',function(){start('QUASISTATIC','REVERSE');});"
                + "on('sysid-df',function(){start('DYNAMIC','FORWARD');});"
                + "on('sysid-dr',function(){start('DYNAMIC','REVERSE');});"
                + "on('sysid-abort',function(){call('/abort','POST').then(show);});"
                + "on('sysid-clear',function(){call('/clear','POST').then(show);});"
                + "on('sysid-fit',function(){"
                + "var g=el('sysid-gravity').value;"
                + "call('/fit'+(g?'?gravity='+g:''),'POST')"
                + ".then(function(d){if(d.error)show(d);else{showFit(d.fit);refresh();}});});"
                + "function copy(id){var t=el(id);t.select();"
                + "if(navigator.clipboard)navigator.clipboard.writeText(t.value);"
                + "else document.execCommand('copy');}"
                + "on('sysid-copy-java',function(){copy('sysid-java');});"
                + "on('sysid-copy-kotlin',function(){copy('sysid-kotlin');});"
                + "var sel=el('sysid-mechanism');"
                + "if(sel)sel.addEventListener('change',refresh);"
                + "refresh();setInterval(refresh,500);"
                + "})();</script>";
    }

    private static String button(String id, String label) {
        return "<button type=\"button\" class=\"btn btn-sm\" id=\"" + id + "\">"
                + label + "</button>";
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
        return "sysid".equals(route) ? "" : route;
    }
}
