package com.rmsftc.utils.ftc.dashboard.pages;

import com.rmsftc.utils.ftc.dashboard.Json;
import com.rmsftc.utils.ftc.dashboard.Page;
import com.rmsftc.utils.ftc.dashboard.Request;
import com.rmsftc.utils.ftc.dashboard.Response;
import com.rmsftc.utils.power.HardwareScheduler;
import com.rmsftc.utils.power.LoopProfiler;
import com.rmsftc.utils.power.PowerSystem;
import com.rmsftc.utils.power.ScheduleResult;
import com.rmsftc.utils.power.ScheduledTaskStats;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The loop scheduler page: loop rate/period and overruns from the
 * {@link LoopProfiler}, plus every {@link HardwareScheduler} task —
 * kind (read/write), period, phase, priority, runs, deferrals,
 * failures, and mean/max duration — refreshed once a second. This
 * is the page that answers "which hardware call is spiking the
 * loop, and is the staggering actually spreading it out?"
 *
 * <pre>
 * PowerSystem power = PowerSystem.shared();
 * power.scheduler().read("bulk-read", 1, () -&gt; hub.bulkRead());
 * power.scheduler().write("servos", 2, () -&gt; servos.write());
 * dashboard.addPage(new LoopSchedulerPage());   // shows PowerSystem.shared()
 * dashboard.addPage(new PowerPage());           // brownout + current budget
 * // or, for an isolated system:
 * dashboard.addPage(new LoopSchedulerPage(power));
 * </pre>
 *
 * <p>Like {@link PowerPage}, this page lives in the {@code ftc}
 * module because the dashboard {@link Page} type does; the
 * scheduler/profiler model ({@code com.rmsftc.utils.power}) is
 * pure JVM and never depends back on {@code ftc}.
 *
 * <p>API:
 * <ul>
 *   <li>{@code GET /api/page/loop-scheduler/data} — loop stats,
 *       scheduler caps/totals, per-task stats, last run</li>
 *   <li>{@code POST /api/page/loop-scheduler/enable?name=<task>} /
 *       {@code disable?name=<task>} — enable/disable one task
 *       (pit debugging: "is it the color sensor read?")</li>
 *   <li>{@code POST /api/page/loop-scheduler/reset} — clear
 *       scheduler + profiler statistics and re-phase schedules
 *       (registrations and caps stay; pending one-shots drop)</li>
 * </ul>
 *
 * <p>Enabling/disabling a task is a real robot-behavior change,
 * offered deliberately for pit diagnosis — like the rest of
 * UtilDashboard there is no authentication beyond the dashboard's
 * own (none by default), so trusted network / pit use only.
 * Periods, phases, and caps are set in robot code and are not
 * editable here.
 */
public class LoopSchedulerPage extends Page {
    private final PowerSystem power;

    /** A page showing {@link PowerSystem#shared()}. */
    public LoopSchedulerPage() {
        this(PowerSystem.shared());
    }

    /** A page showing one specific power system. */
    public LoopSchedulerPage(PowerSystem power) {
        this.power = Objects.requireNonNull(power, "power");
    }

    /** The power system this page displays. */
    public PowerSystem getPowerSystem() {
        return power;
    }

    @Override public String id() { return "loop-scheduler"; }
    @Override public String title() { return "Loop Scheduler"; }
    @Override public String description() {
        return "Loop timing and staggered hardware read/write tasks.";
    }
    @Override public int order() { return 32; }

    @Override public Response onApi(Request request) {
        String route = PowerPage.route(request, "loop-scheduler");
        boolean post = "POST".equalsIgnoreCase(request.method());
        if (route.isEmpty() || "data".equals(route)) {
            return Response.json(dataJson());
        }
        if (("enable".equals(route) || "disable".equals(route)) && post) {
            String name = request.param("name", "");
            if (name.isEmpty()) {
                return Response.json(400, Json.obj()
                        .put("error", "missing name parameter").build());
            }
            boolean changed = power.scheduler()
                    .setEnabled(name, "enable".equals(route));
            if (!changed) {
                return Response.json(404, Json.obj()
                        .put("error", "unknown task: " + name).build());
            }
            return Response.json(Json.obj()
                    .put("ok", true)
                    .put("name", name)
                    .put("enabled", "enable".equals(route))
                    .putRaw("data", dataJson())
                    .build());
        }
        if ("reset".equals(route) && post) {
            power.scheduler().reset();
            power.profiler().reset();
            return Response.json(dataJson());
        }
        return Response.notFound();
    }

    /** The {@code data} payload: loop + scheduler picture as JSON. */
    public String dataJson() {
        LoopProfiler profiler = power.profiler();
        HardwareScheduler scheduler = power.scheduler();

        List<String> sectionJson = new ArrayList<>();
        for (com.rmsftc.utils.power.SectionStats section
                : profiler.snapshot()) {
            sectionJson.add(PowerPage.sectionJson(section));
        }
        String loopJson = Json.obj()
                .put("summary", profiler.summary())
                .put("hz", profiler.getLoopHz())
                .put("count", profiler.getLoopCount())
                .put("budgetMillis", profiler.getLoopBudgetMillis())
                .put("overruns", profiler.getOverrunCount())
                .put("lastBodyMillis", profiler.getLastLoopBodyMillis())
                .putRaw("period", PowerPage.sectionJson(
                        profiler.getLoopStats()))
                .putRaw("sections", "[" + PowerPage.join(sectionJson) + "]")
                .build();

        List<String> taskJson = new ArrayList<>();
        for (ScheduledTaskStats task : scheduler.snapshot()) {
            taskJson.add(Json.obj()
                    .put("name", task.getName())
                    .put("kind", task.getKind().name())
                    .put("periodLoops", task.getPeriodLoops())
                    .put("phase", task.getPhase())
                    .put("priority", task.getPriority())
                    .put("enabled", task.isEnabled())
                    .put("oneShot", task.isOneShot())
                    .put("runs", task.getRunCount())
                    .put("deferred", task.getDeferredCount())
                    .put("failures", task.getFailureCount())
                    .put("meanDurationMillis",
                            task.getMeanDurationMillis())
                    .put("maxDurationMillis", task.getMaxDurationMillis())
                    .put("lastDurationMillis",
                            task.getLastDurationMillis())
                    .put("nextDueLoop", task.getNextDueLoop())
                    .put("line", task.line())
                    .build());
        }
        ScheduleResult last = scheduler.getLastResult();
        String lastJson = Json.obj()
                .put("loopIndex", last.getLoopIndex())
                .putRaw("ran", stringArray(last.getRan()))
                .putRaw("deferred", stringArray(last.getDeferred()))
                .putRaw("failed", stringArray(last.getFailed()))
                .put("durationMillis", last.getDurationMillis())
                .put("summary", last.summary())
                .build();
        String schedulerJson = Json.obj()
                .put("summary", scheduler.summary())
                .put("loopIndex", scheduler.getLoopIndex())
                .put("taskCount", scheduler.size())
                .put("maxTasksPerLoop", scheduler.getMaxTasksPerLoop())
                .put("timeBudgetMillis", scheduler.getTimeBudgetMillis())
                .put("totalRuns", scheduler.getTotalRuns())
                .put("totalDeferred", scheduler.getTotalDeferred())
                .put("totalFailures", scheduler.getTotalFailures())
                .putRaw("dueNextLoop", stringArray(scheduler.dueNextLoop()))
                .putRaw("last", lastJson)
                .putRaw("tasks", "[" + PowerPage.join(taskJson) + "]")
                .build();

        return Json.obj()
                .put("summary", profiler.summary() + " | "
                        + scheduler.summary())
                .putRaw("loop", loopJson)
                .putRaw("scheduler", schedulerJson)
                .build();
    }

    private static String stringArray(List<String> values) {
        List<String> quoted = new ArrayList<>();
        for (String value : values) {
            quoted.add(Json.quote(value));
        }
        return "[" + PowerPage.join(quoted) + "]";
    }

    @Override public String html() {
        return "<div class=\"card\" id=\"loop-scheduler-card\">"
                + "<div class=\"toolbar\"><strong>Loop scheduler</strong>"
                + "<span class=\"spacer\"></span>"
                + "<button type=\"button\" class=\"btn btn-sm\" "
                + "id=\"loop-scheduler-reset\">Reset stats</button></div>"
                + "<p id=\"loop-scheduler-loop\"><strong>Loading…</strong></p>"
                + "<p class=\"muted\" id=\"loop-scheduler-summary\"></p>"
                + "<h4>Hardware tasks</h4>"
                + "<div id=\"loop-scheduler-tasks\"></div>"
                + "<h4>Loop sections</h4>"
                + "<div id=\"loop-scheduler-sections\"></div>"
                + "<p class=\"muted\">Disabling a task stops that "
                + "hardware read/write until re-enabled — pit "
                + "diagnosis only. Periods, phases, and caps are set "
                + "in robot code.</p>"
                + "</div>"
                + "<script>(function(){"
                + "var base=(typeof panelBase==='function')"
                + "?panelBase('loop-scheduler')"
                + ":'/api/page/loop-scheduler';"
                + "function el(id){return document.getElementById(id);}"
                + "function call(path,method){"
                + "return fetch(base+path,{method:method||'GET'})"
                + ".then(function(r){return r.json();});}"
                // All server text goes through textContent, never
                // innerHTML: task/section names are robot-supplied
                // strings, not markup.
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
                + "function fmt(v,d){return v==null?'':Number(v).toFixed(d);}"
                + "function toggleButton(task){"
                + "var b=document.createElement('button');"
                + "b.type='button';b.className='btn btn-sm';"
                + "b.textContent=task.enabled?'Disable':'Enable';"
                + "b.addEventListener('click',function(){"
                + "call('/'+(task.enabled?'disable':'enable')"
                + "+'?name='+encodeURIComponent(task.name),'POST')"
                + ".then(function(d){show(d.data||d);});});"
                + "return b;}"
                + "function show(d){if(!d)return;"
                + "if(d.error){el('loop-scheduler-loop')"
                + ".textContent='Error: '+d.error;return;}"
                + "el('loop-scheduler-loop').textContent=d.loop.summary;"
                + "el('loop-scheduler-summary')"
                + ".textContent=d.scheduler.summary"
                + "+' | last: '+d.scheduler.last.summary;"
                + "var tasks=el('loop-scheduler-tasks');tasks.innerHTML='';"
                + "if(d.scheduler.tasks.length){"
                + "tasks.appendChild(table("
                + "['Task','Kind','Every','Phase','Runs','Deferred',"
                + "'Failures','Mean ms','Max ms',''],"
                + "d.scheduler.tasks.map(function(t){return [t.name"
                + "+(t.enabled?'':' (disabled)'),t.kind,t.periodLoops,"
                + "t.phase,t.runs,t.deferred,t.failures,"
                + "fmt(t.meanDurationMillis,2),fmt(t.maxDurationMillis,2),"
                + "toggleButton(t)];})));}"
                + "var sections=el('loop-scheduler-sections');"
                + "sections.innerHTML='';"
                + "if(d.loop.sections.length){"
                + "sections.appendChild(table("
                + "['Section','Mean ms','p95 ms','Max ms','n'],"
                + "d.loop.sections.map(function(s){return [s.name,"
                + "fmt(s.meanMillis,2),fmt(s.p95Millis,2),"
                + "fmt(s.maxMillis,2),s.count];})));}"
                + "}"
                + "function refresh(){call('/data').then(show)"
                + ".catch(function(e){"
                + "el('loop-scheduler-loop').textContent=''+e;});}"
                + "var reset=el('loop-scheduler-reset');"
                + "if(reset)reset.addEventListener('click',function(){"
                + "call('/reset','POST').then(show);});"
                + "refresh();setInterval(refresh,1000);"
                + "})();</script>";
    }
}
