package com.rmsftc.utils.ftc.dashboard;

import com.rmsftc.utils.ftc.dashboard.logger.LoggerPage;
import com.rmsftc.utils.ftc.dashboard.pages.DriverStationPage;
import com.rmsftc.utils.ftc.dashboard.pages.HomePage;
import com.rmsftc.utils.logger.Logger;

import java.io.File;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A web dashboard for the robot, served from the Control Hub on port
 * {@value DashboardServer#DEFAULT_PORT} by default. The default pages
 * are Home, DriverStation (OpMode control, live telemetry, graph,
 * editable config, and logcat as panels on one page), and Log Files.
 *
 * <pre>{@code
 * UtilDashboard dashboard = UtilDashboard.create()
 *         .title("Chimera")
 *         .subtitle("20373 · BIOBUZZ")
 *         .addDefaultPages()
 *         .start();
 * // Open http://<control-hub-ip>:20373/ in a browser.
 * dashboard.telemetry().addData("Shooter RPM", rpm);
 * dashboard.telemetry().update();
 * dashboard.graphs().add("flywheel", rpm);
 * dashboard.config().registerDouble("Shooter", "targetRpm",
 *         () -> targetRpm, value -> targetRpm = value, 0, 6000);
 * }</pre>
 *
 * <p>Custom pages extend {@link Page} and are added with
 * {@link #addPage(Page)}; {@link #homePage(Page)} also makes a page the
 * one shown at {@code /}. The DriverStation panel classes
 * ({@code OpModePage}, {@code TelemetryPage}, {@code GraphPage},
 * {@code ConfigPage}, {@code LogcatPage}) can also be added directly
 * if a standalone page is wanted next to the DriverStation. If
 * {@link #start()} is called with no pages, the default pages are
 * added automatically.
 *
 * <p>While running, a daemon ticker broadcasts telemetry, graph, and
 * OpMode state to connected browsers every
 * {@link #broadcastIntervalMs(long)} (250 ms default; {@code 0} disables)
 * so the live pages update without polling. Robot code can also push
 * explicitly with {@link #broadcast(String, String)} and
 * {@link #navigate(String)}.
 *
 * <p>All configuration methods return {@code this} for chaining and are
 * safe to call before or after {@link #start()} (port changes apply on
 * the next start). Server work happens on daemon threads.
 *
 * <p><b>Lifecycle:</b> unlike FTC Dashboard / Panels, this is not an
 * always-on service — nothing is served until {@link #start()}, and
 * {@link #stop()} ends it. If you start it inside an OpMode and stop it
 * when that OpMode ends, the dashboard (including the DriverStation) is
 * only reachable while that OpMode runs. A fresh {@link #create()}
 * starts with empty page, config, and graph registries; dashboard
 * telemetry is shared and is not automatically cleared. To init/start
 * OpModes from the browser, start the dashboard once, outside any single
 * OpMode, and leave it running. Several dashboards may serve at once
 * on different ports; starting one on a port another dashboard is
 * serving stops only that dashboard. {@link #start()} and
 * {@link #stop()} are thread-safe and serialized.
 *
 * <p><b>Safety:</b> there is no password. Anyone who can reach the robot
 * on the network can view telemetry, edit config values, init/start/stop
 * OpModes, and download/delete log files. Pit/practice use only — check
 * the current FTC game manual and event rules on wireless communication
 * before enabling it at a competition. Config edits are in memory only:
 * they are not saved to disk or written back into your code, so copy
 * tuned values into code yourself.
 */
public final class UtilDashboard implements DashboardContext {

    // Note: DashboardContext.pages() returns PageControl while
    // DashboardServer.Handler.pages() returns List<Page>, so one class
    // cannot implement both interfaces directly. The server is handed
    // the serverHandler adapter below, which delegates to this dashboard;
    // the Handler-shaped methods (handle/onWsMessage/homeJson/…) are
    // public on this class as well.

    /** Default port ({@value DashboardServer#DEFAULT_PORT}). Note this is
     *  not FTC Dashboard's 8080 — open {@code http://<robot-ip>:20373/}. */
    public static final int DEFAULT_PORT = DashboardServer.DEFAULT_PORT;

    /** Default log directory handed to {@link LoggerPage}. */
    public static final String DEFAULT_LOG_DIRECTORY = "/sdcard/FIRST/logs";

    private static volatile UtilDashboard instance;
    // Serializes every dashboard's start()/stop() transition, so two
    // threads (or two dashboards racing for one port) cannot interleave
    // a takeover/bind/stop halfway. Reentrant, so start() may stop the
    // previous dashboard on its port while holding it. Lock order is
    // lifecycle lock -> instance lock; no instance-lock holder calls
    // start()/stop(), so the order is never inverted.
    private static final Object LIFECYCLE_LOCK = new Object();
    // Dashboards currently serving, keyed by bound port. Guarded by
    // LIFECYCLE_LOCK. Several dashboards may serve at once on different
    // ports; starting one on an occupied port stops only the dashboard
    // on that port.
    private static final Map<Integer, UtilDashboard> servingByPort =
            new LinkedHashMap<Integer, UtilDashboard>();

    private final Object lock = new Object();
    private final LinkedHashMap<String, Page> pagesById =
            new LinkedHashMap<String, Page>();
    private final ConfigRegistry config = new ConfigRegistry();
    // Shared instance on purpose: DashboardTelemetry.inject(telemetry)
    // captures into DashboardTelemetry.shared(), so the page/ticker must
    // read that same instance or injected telemetry never appears.
    private final DashboardTelemetry telemetry = DashboardTelemetry.shared();
    private final GraphRegistry graphs = new GraphRegistry();
    // Volatile + replaceable via opModeControl(...) so the desktop
    // simulator (tools/dashboard-sim) and tests can substitute a fake
    // OpMode list/state for the real robot one.
    private volatile OpModeControl opModes = new FtcOpModeControl();
    private final PageControl pageControl = new PageControlImpl();

    private int port = DashboardServer.DEFAULT_PORT;
    private String title = "UtilDashboard";
    private String subtitle = "";
    private String accentColor = "#4f8cff";
    private String homePageId;
    private File logDirectory = new File(DEFAULT_LOG_DIRECTORY);
    private volatile long broadcastIntervalMs = 250;
    private boolean autoGraphTelemetry = true;
    private volatile boolean locked;
    private java.util.function.Supplier<Double> batteryVoltageSupplier;
    private final AtomicBoolean tickerFailureLogged = new AtomicBoolean();

    private volatile DashboardServer server;
    private volatile Thread ticker;

    /**
     * Creates a standalone dashboard. Prefer {@link #create()} /
     * {@link #getInstance()}: this constructor does not register the
     * {@link #getInstance()} singleton (until {@link #start()}), so code
     * publishing through {@code getInstance()} would talk to a different
     * dashboard than this one.
     */
    public UtilDashboard() {
    }

    /**
     * Creates a <em>new</em> dashboard (empty pages/config/graphs) and
     * makes it the {@link #getInstance()} singleton, replacing any
     * previous one. A previously started dashboard still serving on the
     * same port (e.g. left behind by an OpMode that crashed before
     * {@link #stop()}) is stopped by this one's {@link #start()}.
     * Call this once; use {@link #getInstance()} to
     * reach the same dashboard from other classes.
     */
    public static UtilDashboard create() {
        UtilDashboard dashboard = new UtilDashboard();
        instance = dashboard;
        return dashboard;
    }

    /** Alias for {@link #create()} (this class is its own builder). */
    public static UtilDashboard builder() {
        return create();
    }

    /**
     * The shared dashboard, created on first use. Handy for code that
     * wants to publish telemetry/config without holding a reference.
     */
    public static UtilDashboard getInstance() {
        UtilDashboard current = instance;
        if (current == null) {
            synchronized (UtilDashboard.class) {
                current = instance;
                if (current == null) {
                    current = new UtilDashboard();
                    instance = current;
                }
            }
        }
        return current;
    }

    // ------------------------------------------------------------------
    // Configuration (fluent)
    // ------------------------------------------------------------------

    /**
     * Port to serve on (default {@link #DEFAULT_PORT}). Changing it
     * while running has no effect until the next {@link #start()}.
     */
    public UtilDashboard port(int port) {
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException(
                    "port must be 0-65535, got " + port);
        }
        synchronized (lock) {
            this.port = port;
        }
        return this;
    }

    /** Dashboard title shown in the sidebar, hero, and browser tab. */
    public UtilDashboard title(String title) {
        synchronized (lock) {
            this.title = title == null || title.trim().isEmpty()
                    ? "UtilDashboard" : title.trim();
        }
        return this;
    }

    /** Subtitle shown under the title. */
    public UtilDashboard subtitle(String subtitle) {
        synchronized (lock) {
            this.subtitle = subtitle == null ? "" : subtitle.trim();
        }
        return this;
    }

    /** Accent color (CSS color, e.g. {@code "#ff7a1a"}). */
    public UtilDashboard accentColor(String accentColor) {
        synchronized (lock) {
            this.accentColor = accentColor == null || accentColor.trim().isEmpty()
                    ? "#4f8cff" : accentColor.trim();
        }
        return this;
    }

    /** Alias for {@link #accentColor(String)}. */
    public UtilDashboard accent(String accentColor) {
        return accentColor(accentColor);
    }

    /**
     * Locks every page group's layout: browsers cannot drag
     * panels to rearrange {@link PageGroup}s (the DriverStation
     * included). A group can also lock itself with
     * {@link PageGroup#locked(boolean)}; either lock wins.
     * Default unlocked (drag to rearrange, persisted per
     * browser). Lock it for pit/competition displays.
     */
    public UtilDashboard locked(boolean locked) {
        this.locked = locked;
        broadcast("pages", "{}");
        return this;
    }

    /** True if drag-to-rearrange is disabled dashboard-wide. */
    public boolean isLocked() {
        return locked;
    }

    /**
     * Directory the logger page lists/downloads from. Safe to call
     * before or after {@link #addDefaultPages()}: if a logger page is
     * already added, it is replaced with one over the new directory.
     */
    public UtilDashboard logDirectory(File logDirectory) {
        if (logDirectory == null) {
            return this;
        }
        boolean replaceLogger;
        synchronized (lock) {
            this.logDirectory = logDirectory;
            replaceLogger = pagesById.get("logger") instanceof LoggerPage;
        }
        if (replaceLogger) {
            addPage(new LoggerPage(logDirectory));
        }
        return this;
    }

    /**
     * How often live state (telemetry/graph/OpMode) is broadcast to
     * browsers while running. {@code 0} or negative disables the ticker;
     * the UI still polls. Takes effect immediately, even while running.
     */
    public UtilDashboard broadcastIntervalMs(long intervalMs) {
        synchronized (lock) {
            this.broadcastIntervalMs = intervalMs;
        }
        return this;
    }

    /**
     * Whether the ticker graphs the latest published numeric telemetry
     * packet (default true). Each packet is sampled at most once using
     * its publish time. For every loop sample, use {@link #graphs()}
     * directly and turn this off for the same captions.
     */
    public UtilDashboard autoGraphTelemetry(boolean enabled) {
        synchronized (lock) {
            this.autoGraphTelemetry = enabled;
        }
        return this;
    }

    /**
     * Battery voltage source for the home/status payload, e.g.
     * {@code () -> hardwareMap.voltageSensor.iterator().next().getVoltage()}.
     * Panels/Pulse read this automatically; UtilDashboard has no
     * HardwareMap of its own, so the team supplies the sensor. Values
     * are smoothed (EMA) so the display does not jump with load.
     */
    public UtilDashboard batteryVoltage(
            java.util.function.Supplier<Double> supplier) {
        synchronized (lock) {
            this.batteryVoltageSupplier = supplier;
            smoothedBatteryVoltage = Double.NaN;
        }
        return this;
    }

    private volatile double smoothedBatteryVoltage = Double.NaN;

    /** Smoothed battery voltage, or NaN when no supplier/value. */
    public double batteryVoltage() {
        java.util.function.Supplier<Double> supplier;
        synchronized (lock) {
            supplier = batteryVoltageSupplier;
        }
        if (supplier == null) {
            return Double.NaN;
        }
        try {
            Double value = supplier.get();
            synchronized (lock) {
                if (supplier == batteryVoltageSupplier
                        && value != null && Double.isFinite(value) && value > 0) {
                    double previous = smoothedBatteryVoltage;
                    smoothedBatteryVoltage = Double.isNaN(previous)
                            ? value : previous + 0.2 * (value - previous);
                }
                return smoothedBatteryVoltage;
            }
        } catch (RuntimeException e) {
            return smoothedBatteryVoltage;
        }
    }

    public String getTitle() {
        synchronized (lock) {
            return title;
        }
    }

    public String getSubtitle() {
        synchronized (lock) {
            return subtitle;
        }
    }

    public String getAccentColor() {
        synchronized (lock) {
            return accentColor;
        }
    }

    // ------------------------------------------------------------------
    // Pages
    // ------------------------------------------------------------------

    /**
     * Adds a page (replacing any page with the same id — so a custom page
     * with id {@code "driverstation"} replaces that default page, while
     * one with a panel id such as {@code "config"} adds a standalone
     * page next to it; calling {@link #addDefaultPages()} afterwards
     * would replace a same-id page of yours; the replaced page gets
     * {@link Page#onDetach()}) and attaches this dashboard as its
     * {@link DashboardContext}. Safe to call while running.
     *
     * @throws IllegalArgumentException if {@code page.id()} is not
     *         URL-safe (letters, digits, {@code -}, {@code _}, starting
     *         with a letter or digit) — such an id could never be routed
     *         to, so it fails here instead of silently 404ing
     */
    public UtilDashboard addPage(Page page) {
        if (page == null) {
            return this;
        }
        String id = page.id();
        if ("ws".equals(id) || "api".equals(id) || "assets".equals(id)) {
            // These collide with server routes (/<id> would never
            // reach the page), so reject instead of silently shadowing.
            throw new IllegalArgumentException(
                    "page id \"" + id + "\" is reserved by the dashboard server");
        }
        if (id == null || !id.matches("[A-Za-z0-9][A-Za-z0-9_-]*")) {
            throw new IllegalArgumentException(
                    "page id must be URL-safe (letters, digits, '-' or '_',"
                            + " starting with a letter or digit), got \""
                            + id + "\" from " + page.getClass().getName());
        }
        page.attach(this);
        Page replaced;
        synchronized (lock) {
            replaced = pagesById.put(id, page);
            if (homePageId == null && "home".equals(id)) {
                homePageId = id;
            }
        }
        if (replaced != null && replaced != page) {
            detachQuietly(replaced);
        }
        broadcast("pages", "{}");
        return this;
    }

    /** Adds several pages; see {@link #addPage(Page)}. */
    public UtilDashboard addPages(Page... pages) {
        if (pages != null) {
            for (Page page : pages) {
                addPage(page);
            }
        }
        return this;
    }

    /** Adds a page and makes it the home page shown at {@code /}. */
    public UtilDashboard homePage(Page page) {
        addPage(page);
        if (page != null) {
            synchronized (lock) {
                homePageId = page.id();
            }
        }
        return this;
    }

    /** Makes an already-added page the home page. */
    public UtilDashboard homePageId(String pageId) {
        synchronized (lock) {
            this.homePageId = pageId;
        }
        return this;
    }

    /**
     * Removes a page by id, calling its {@link Page#onDetach()}.
     * Returns true if one was present.
     */
    public boolean removePage(String pageId) {
        Page removed;
        synchronized (lock) {
            removed = pagesById.remove(pageId);
            if (removed != null && pageId != null && pageId.equals(homePageId)) {
                homePageId = null;
            }
        }
        if (removed != null) {
            detachQuietly(removed);
            broadcast("pages", "{}");
        }
        return removed != null;
    }

    /** Detach outside the lock; a broken onDetach must not break page management. */
    private static void detachQuietly(Page page) {
        try {
            page.detach();
        } catch (RuntimeException ignored) {
            // The page is already out of the registry either way.
        }
    }

    /**
     * Adds the built-in pages: Home, DriverStation (OpModes,
     * Telemetry, Graph, Config, and Logcat panels on one page), and
     * Log Files (listing {@link #logDirectory(File)}).
     */
    public UtilDashboard addDefaultPages() {
        File dir;
        synchronized (lock) {
            dir = logDirectory;
        }
        return addDefaultPages(dir);
    }

    /** {@link #addDefaultPages()} with an explicit log directory. */
    public UtilDashboard addDefaultPages(File logDir) {
        if (logDir != null) {
            logDirectory(logDir);
        }
        addPage(new HomePage());
        addPage(new DriverStationPage());
        File dir;
        synchronized (lock) {
            dir = logDirectory;
            if (homePageId == null) {
                homePageId = "home";
            }
        }
        addPage(new LoggerPage(dir));
        return this;
    }

    // ------------------------------------------------------------------
    // Registries / context
    // ------------------------------------------------------------------

    @Override
    public OpModeControl opModes() {
        return opModes;
    }

    /**
     * The concrete FTC OpMode control behind {@link #opModes()}, or
     * {@code null} if a custom control was installed with
     * {@link #opModeControl(OpModeControl)}.
     */
    public FtcOpModeControl ftcOpModes() {
        OpModeControl current = opModes;
        return current instanceof FtcOpModeControl
                ? (FtcOpModeControl) current : null;
    }

    /**
     * Replaces the OpMode control (default: {@link FtcOpModeControl}
     * over the robot's OpMode manager). For the desktop simulator
     * ({@code tools/dashboard-sim}) and tests, which substitute a fake
     * OpMode list/state; robot code normally never calls this. Passing
     * {@code null} restores the default FTC control. Safe to call
     * before or after {@link #start()}; connected browsers are pushed
     * the new state on the next broadcast tick.
     */
    public UtilDashboard opModeControl(OpModeControl control) {
        opModes = control == null ? new FtcOpModeControl() : control;
        return this;
    }

    @Override
    public DashboardTelemetry telemetry() {
        return telemetry;
    }

    @Override
    public PageControl pages() {
        return pageControl;
    }

    @Override
    public ConfigRegistry config() {
        return config;
    }

    @Override
    public GraphRegistry graphs() {
        return graphs;
    }

    public ConfigRegistry getConfig() {
        return config;
    }

    public DashboardTelemetry getTelemetry() {
        return telemetry;
    }

    public GraphRegistry getGraphs() {
        return graphs;
    }

    public OpModeControl getOpModes() {
        return opModes;
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    /**
     * Starts serving. Adds the default pages first if none were added.
     * No-op if already running. Another UtilDashboard still serving on
     * the same port is stopped first; dashboards serving on other
     * ports are left running, so several dashboards can serve at once
     * on different ports. Bind failures (port held by another app) are
     * logged rather than thrown, so callers need no try/catch in
     * OpMode code; use {@link #isRunning()} to confirm.
     *
     * <p>Thread-safe: start/stop transitions are serialized across all
     * dashboards, so concurrent calls take effect one at a time in
     * some order — never a double-bind or a half-started server.
     */
    public UtilDashboard start() {
        // The whole transition (takeover stop, bind, registration)
        // runs under LIFECYCLE_LOCK: a concurrent start()/stop() on
        // this or another dashboard waits, then sees the finished
        // state instead of racing the bind.
        synchronized (LIFECYCLE_LOCK) {
            int wantedPort;
            synchronized (lock) {
                if (server != null && server.isRunning()) {
                    return this;
                }
                wantedPort = port;
            }
            if (wantedPort != 0) {
                UtilDashboard previous = servingByPort.get(wantedPort);
                if (previous != null && previous != this) {
                    // Stop only the dashboard on this port; its stop()
                    // unregisters it. Dashboards on other ports keep
                    // serving.
                    previous.stop();
                }
            }
            synchronized (lock) {
                if (server != null && server.isRunning()) {
                    return this;
                }
                if (server != null) {
                    // A previous server that died without stop():
                    // clear it (and its registry entry/ticker) so the
                    // fresh bind below is the only generation.
                    stopLocked();
                }
                if (pagesById.isEmpty()) {
                    // Releasing the lock is unnecessary: addPage re-enters it.
                    addDefaultPages();
                }
                if (homePageId == null && !pagesById.isEmpty()) {
                    homePageId = pagesById.containsKey("home")
                            ? "home" : pagesById.keySet().iterator().next();
                }
                DashboardServer newServer = new DashboardServer(port, serverHandler);
                IOException bindFailure = null;
                // Brief retry: after a takeover stop (or a stop/start
                // cycle) the old listener's port can take a moment to
                // become bindable again even though close() returned,
                // so an immediate bind can fail spuriously. A port
                // genuinely held by another app still fails, just
                // after this short grace period.
                long deadline = System.nanoTime()
                        + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(500);
                while (true) {
                    try {
                        newServer.start();
                        bindFailure = null;
                        break;
                    } catch (IOException e) {
                        bindFailure = e;
                        if (System.nanoTime() >= deadline) {
                            break;
                        }
                        try {
                            Thread.sleep(25);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
                if (bindFailure != null) {
                    Logger.warn("UtilDashboard",
                            "could not bind port " + port + ": "
                                    + bindFailure.getMessage());
                    return this;
                }
                server = newServer;
                lastBroadcast.clear();
                tickerFailureLogged.set(false);
                instance = this;
                // Keyed by the bound port, so port(0) dashboards are
                // registered under their ephemeral port and a later
                // start() on that exact port takes over correctly.
                servingByPort.put(newServer.getPort(), this);
                startTickerLocked();
                return this;
            }
        }
    }

    /**
     * Stops serving and disconnects browsers. Safe to call when
     * stopped, and from any thread: it is serialized with
     * {@link #start()}, so it either runs before a concurrent start
     * (which then binds cleanly) or after it (stopping that server) —
     * never halfway through one.
     */
    public UtilDashboard stop() {
        synchronized (LIFECYCLE_LOCK) {
            synchronized (lock) {
                stopLocked();
            }
        }
        return this;
    }

    /**
     * Stops the current server generation and unregisters this
     * dashboard. Caller must hold LIFECYCLE_LOCK and {@code lock}.
     * server.stop() only closes sockets (disconnect callbacks run on
     * connection threads), so holding the locks through it cannot
     * deadlock against them, and no concurrent start() can try to
     * bind the port while the old server still holds it.
     */
    private void stopLocked() {
        DashboardServer current = server;
        server = null;
        Thread currentTicker = ticker;
        ticker = null;
        if (currentTicker != null) {
            currentTicker.interrupt();
        }
        if (current != null) {
            current.stop();
            // Remove only our own entry: a successor may already be
            // registered on this port, and stopping a stale dashboard
            // must not unregister (or otherwise disturb) it.
            if (servingByPort.get(current.getPort()) == this) {
                servingByPort.remove(current.getPort());
            }
        }
    }

    public boolean isRunning() {
        DashboardServer current = server;
        return current != null && current.isRunning();
    }

    /** The bound port while running, else the configured port. */
    public int getPort() {
        DashboardServer current = server;
        if (current != null && current.isRunning()) {
            return current.getPort();
        }
        synchronized (lock) {
            return port;
        }
    }

    /**
     * {@code http://<this-device-ip>:<port>/} — the address to open in a
     * browser on the same network. Falls back to {@code 127.0.0.1} when
     * no LAN address is found.
     */
    public String getUrl() {
        return "http://" + localAddress() + ":" + getPort() + "/";
    }

    /** Alias for {@link #getUrl()}. */
    public String url() {
        return getUrl();
    }

    private static String localAddress() {
        try {
            Enumeration<NetworkInterface> interfaces =
                    NetworkInterface.getNetworkInterfaces();
            String fallback = null;
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                if (!iface.isUp() || iface.isLoopback() || iface.isVirtual()) {
                    continue;
                }
                Enumeration<InetAddress> addresses = iface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        String host = address.getHostAddress();
                        if (address.isSiteLocalAddress()) {
                            return host;
                        }
                        if (fallback == null) {
                            fallback = host;
                        }
                    }
                }
            }
            if (fallback != null) {
                return fallback;
            }
        } catch (Exception ignored) {
        }
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception ignored) {
            return "127.0.0.1";
        }
    }

    private void startTickerLocked() {
        // Always start the ticker and re-read the interval each round, so
        // broadcastIntervalMs(...) takes effect live (including turning
        // a disabled ticker back on) instead of only at start(). Bound
        // to this server generation: after a stop/start cycle a
        // lingering ticker must not run alongside the new one.
        final DashboardServer generation = server;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (server == generation && generation.isRunning()) {
                    long interval = broadcastIntervalMs;
                    try {
                        Thread.sleep(interval <= 0 ? 250 : interval);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (interval <= 0) {
                        continue;
                    }
                    if (server != generation
                            || generation.clientCount() == 0) {
                        continue;
                    }
                    try {
                        broadcastLiveState(generation);
                    } catch (RuntimeException e) {
                        // User-supplied suppliers/OpModeControl must not
                        // kill this thread (fatal to the app on Android).
                        if (tickerFailureLogged.compareAndSet(false, true)) {
                            Logger.warn("UtilDashboard ticker",
                                    "broadcast failed; subsequent failures are suppressed", e);
                        }
                    }
                }
            }
        }, "utildashboard-ticker");
        thread.setDaemon(true);
        ticker = thread;
        thread.start();
    }

    // Last payload sent per live type; unchanged state is not re-sent
    // (idle robot = no WiFi traffic, and graph snapshots are the big
    // ones). Guarded by lock.
    private final java.util.Map<String, String> lastBroadcast =
            new java.util.HashMap<String, String>();

    private long lastGraphedSeq;

    void sampleTelemetryGraph() {
        synchronized (lock) {
            if (!autoGraphTelemetry) return;
            DashboardTelemetry.NumericPacket packet = telemetry.numericPacketAfter(lastGraphedSeq);
            if (packet == null) return;
            lastGraphedSeq = packet.seq;
            for (Map.Entry<String, Double> entry : packet.values.entrySet()) {
                graphs.add(entry.getKey(), entry.getValue(), packet.timeMs);
            }
        }
    }

    private void broadcastLiveState(DashboardServer generation) {
        synchronized (lock) {
            if (server != generation) return;
            sampleTelemetryGraph();
        }
        broadcastIfChanged(generation, "telemetry", safeJson(new JsonSource() {
            @Override
            public String get() {
                return telemetry.toJson();
            }
        }));
        broadcastIfChanged(generation, "graph", safeJson(new JsonSource() {
            @Override
            public String get() {
                return graphs.toJson();
            }
        }));
        broadcastIfChanged(generation, "opmode", safeJson(new JsonSource() {
            @Override
            public String get() {
                return opModes.toJson();
            }
        }));
        double voltage = batteryVoltage();
        broadcastIfChanged(generation, "status", "{\"batteryVoltage\":"
                + (Double.isNaN(voltage) ? "null" : ConfigRegistry.numberJson(
                        Math.round(voltage * 100.0) / 100.0)) + "}");
    }

    private void broadcastIfChanged(DashboardServer generation, String type, String jsonPayload) {
        if (jsonPayload == null) {
            return;
        }
        synchronized (lock) {
            if (server != generation || jsonPayload.equals(lastBroadcast.get(type))) {
                return;
            }
            lastBroadcast.put(type, jsonPayload);
        }
        generation.broadcast("{\"type\":" + Json.quote(type) + ",\"payload\":" + jsonPayload + "}");
    }

    private interface JsonSource {
        String get();
    }

    private static String safeJson(JsonSource source) {
        try {
            String json = source.get();
            return json == null || json.trim().isEmpty() ? null : json;
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // Broadcast / navigate (DashboardContext)
    // ------------------------------------------------------------------

    /**
     * Pushes {@code {"type":<type>,"payload":<payload>}} to every
     * connected browser. {@code jsonPayload} is embedded verbatim when
     * it is a well-formed JSON object/array, otherwise sent as a
     * string — malformed JSON is never spliced into the envelope,
     * where it would make the whole message unparseable.
     */
    @Override
    public void broadcast(String type, String jsonPayload) {
        DashboardServer current = server;
        if (current == null || !current.isRunning()) {
            return;
        }
        String trimmed = jsonPayload == null ? null : jsonPayload.trim();
        String payload = trimmed == null ? "null"
                : (trimmed.startsWith("{") || trimmed.startsWith("["))
                        && Json.isValidJson(trimmed) ? trimmed
                : Json.quote(jsonPayload);
        current.broadcast("{\"type\":" + Json.quote(type == null ? "message" : type)
                + ",\"payload\":" + payload + "}");
    }

    /** Pushes a raw message to every connected browser. */
    public void broadcast(String message) {
        DashboardServer current = server;
        if (current != null && current.isRunning() && message != null) {
            current.broadcast(message);
        }
    }

    /** Tells every connected browser to show {@code pageId}. */
    @Override
    public void navigate(String pageId) {
        if (pageId != null) {
            broadcast("navigate", Json.object("page", pageId));
        }
    }

    /** Tells every connected browser to load {@code url}. See {@link PageControl#redirect(String)}. */
    public void redirect(String url) {
        if (url != null) {
            broadcast("redirect", Json.object("url", url));
        }
    }

    // ------------------------------------------------------------------
    // DashboardServer.Handler
    // ------------------------------------------------------------------

    /**
     * Fallback routing for requests the server does not handle itself:
     * {@code /api/pages}, {@code /api/home}, and page APIs (in case a
     * page was added after the server snapshot). Anything else 404s
     * via a {@code null} return.
     */
    public Response handle(Request request) {
        if (request == null) {
            return null;
        }
        if ("/api/home".equals(request.path)) {
            return Response.json(homeJson());
        }
        if ("/api/pages".equals(request.path)) {
            // The server normally answers this; keep a correct fallback.
            List<Page> snapshot = pageSnapshot();
            StringBuilder out = new StringBuilder("{\"homePageId\":");
            out.append(Json.quote(homePageId()));
            out.append(",\"pages\":[");
            boolean first = true;
            for (Page page : snapshot) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                Json.Builder pageJson = Json.obj()
                        .put("id", page.id())
                        .put("title", page.title())
                        .put("description", page.description() == null
                                ? "" : page.description())
                        .put("icon", page.icon() == null ? "" : page.icon())
                        .put("html", page.html() == null ? "" : page.html());
                if (page instanceof PageGroup) {
                    pageJson.putRaw("group",
                            ((PageGroup) page).layoutJson());
                }
                out.append(pageJson.build());
            }
            out.append("]}");
            return Response.json(out.toString());
        }
        if (request.path.startsWith("/api/page/")) {
            String rest = request.path.substring("/api/page/".length());
            int slash = rest.indexOf('/');
            String pageId = slash < 0 ? rest : rest.substring(0, slash);
            Page page = pageControl.page(pageId);
            if (page != null) {
                String subPath = slash < 0 ? "/" : rest.substring(slash);
                return DashboardServer.invokePageApi(page, request, subPath);
            }
        }
        return null;
    }

    /**
     * Routes an inbound WebSocket message: {@code {"type":"navigate",
     * "page":"<id>"}} navigates all browsers; {@code {"page":"<id>", …}}
     * goes to that page's {@link Page#onMessage(String)} (a
     * DriverStation panel id such as {@code "opmodes"} reaches that
     * panel when no standalone page has the id; use
     * {@code {"page":"driverstation","panel":"opmodes", …}} to be
     * explicit); anything else is offered to every page.
     */
    public void onWsMessage(String message) {
        if (message == null || message.trim().isEmpty()) {
            return;
        }
        Map<String, String> fields = Json.parseFlat(message);
        String type = fields.get("type");
        String pageId = fields.get("page");
        if (pageId == null) {
            pageId = fields.get("pageId");
        }
        if ("navigate".equals(type)) {
            String target = pageId != null ? pageId : fields.get("target");
            if (target == null && fields.get("payload") != null) {
                target = Json.getString(fields.get("payload"), "page", null);
            }
            navigate(target);
            return;
        }
        if ("ping".equals(type)) {
            // Deliberately no reply: this handler has no per-sender
            // channel, so answering would broadcast a pong to every
            // browser — one client could spam all the others.
            // (Protocol-level WebSocket ping/pong is handled by the
            // server; the SPA does not send app-level pings.)
            return;
        }
        if (pageId != null) {
            Page page = pageControl.page(pageId);
            if (page == null) {
                // Old panel addressing ({"page":"opmodes",...}): with
                // no standalone page of that id, the DriverStation
                // panel of that name takes it.
                Page driverStation = pageControl.page("driverstation");
                if (driverStation instanceof DriverStationPage
                        && ((DriverStationPage) driverStation)
                                .hasPanel(pageId)) {
                    page = driverStation;
                }
            }
            if (page != null) {
                page.onMessage(message);
                return;
            }
        }
        for (Page page : pageSnapshot()) {
            try {
                page.onMessage(message);
            } catch (RuntimeException ignored) {
                // One page must not break message delivery to the rest.
            }
        }
    }

    /** Sidebar-ordered snapshot of the pages. */
    public List<Page> pageList() {
        return pageSnapshot();
    }

    /** Alias for {@link #pageList()}. */
    public List<Page> pagesList() {
        return pageSnapshot();
    }

    /**
     * The {@link DashboardServer.Handler} view of this dashboard, handed
     * to the server. Exists because {@code Handler.pages()} and
     * {@code DashboardContext.pages()} differ only by return type.
     */
    public DashboardServer.Handler serverHandler() {
        return serverHandler;
    }

    private final DashboardServer.Handler serverHandler =
            new DashboardServer.Handler() {
                @Override
                public Response handle(Request request) {
                    return UtilDashboard.this.handle(request);
                }

                @Override
                public void onWsMessage(String message) {
                    UtilDashboard.this.onWsMessage(message);
                }

                @Override
                public List<Page> pages() {
                    return pageSnapshot();
                }

                @Override
                public String homeJson() {
                    return UtilDashboard.this.homeJson();
                }

                @Override
                public String title() {
                    return UtilDashboard.this.title();
                }

                @Override
                public String subtitle() {
                    return UtilDashboard.this.subtitle();
                }

                @Override
                public String accentColor() {
                    return UtilDashboard.this.accentColor();
                }

                @Override
                public String homePageId() {
                    return UtilDashboard.this.homePageId();
                }

                @Override
                public void onWsConnect(DashboardServer.WsSession session) {
                    UtilDashboard.this.onWsConnect(session);
                }
            };

    private List<Page> pageSnapshot() {
        List<Page> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<Page>(pagesById.values());
        }
        Collections.sort(snapshot, new Comparator<Page>() {
            @Override
            public int compare(Page a, Page b) {
                return Integer.compare(a.order(), b.order());
            }
        });
        return snapshot;
    }

    public String homeJson() {
        List<String> ids = new ArrayList<String>();
        for (Page page : pageSnapshot()) {
            ids.add(page.id());
        }
        // Outside the lock: getUrl() enumerates network interfaces and
        // batteryVoltage() runs user-supplied code (and advances its
        // smoothing average, so it must be called exactly once).
        int port = getPort();
        boolean running = isRunning();
        double voltage = batteryVoltage();
        String url = getUrl();
        synchronized (lock) {
            return Json.obj()
                    .put("title", title)
                    .put("subtitle", subtitle)
                    .put("accent", accentColor)
                    .put("accentColor", accentColor)
                    .put("homePageId", homePageId)
                    .put("port", port)
                    .put("running", running)
                    .put("locked", locked)
                    .put("batteryVoltage", Double.isNaN(voltage)
                            ? null : Math.round(voltage * 100.0) / 100.0)
                    .put("url", url)
                    .put("pages", ids)
                    .build();
        }
    }

    public String title() {
        return getTitle();
    }

    public String subtitle() {
        return getSubtitle();
    }

    public String accentColor() {
        return getAccentColor();
    }

    public String homePageId() {
        synchronized (lock) {
            return homePageId;
        }
    }

    public void onWsConnect(DashboardServer.WsSession session) {
        session.send("{\"type\":\"hello\",\"payload\":" + homeJson() + "}");
        String opModeJson = safeJson(new JsonSource() {
            @Override
            public String get() {
                return opModes.toJson();
            }
        });
        if (opModeJson != null) {
            session.send("{\"type\":\"opmode\",\"payload\":" + opModeJson + "}");
        }
        String telemetryJson = safeJson(new JsonSource() {
            @Override
            public String get() {
                return telemetry.toJson();
            }
        });
        if (telemetryJson != null) {
            session.send("{\"type\":\"telemetry\",\"payload\":" + telemetryJson + "}");
        }
        String graphJson = safeJson(new JsonSource() {
            @Override
            public String get() {
                return graphs.toJson();
            }
        });
        if (graphJson != null) {
            session.send("{\"type\":\"graph\",\"payload\":" + graphJson + "}");
        }
        // A fresh client needs current state even if nothing changed
        // since the last broadcast.
        synchronized (lock) {
            lastBroadcast.clear();
        }
    }

    // ------------------------------------------------------------------
    // PageControl implementation
    // ------------------------------------------------------------------

    private final class PageControlImpl implements PageControl {
        @Override
        public List<Page> pages() {
            return pageSnapshot();
        }

        @Override
        public Page page(String id) {
            if (id == null) {
                return null;
            }
            synchronized (lock) {
                return pagesById.get(id);
            }
        }

        @Override
        public void navigate(String pageId) {
            UtilDashboard.this.navigate(pageId);
        }

        @Override
        public void redirect(String url) {
            if (url != null) {
                broadcast("redirect", Json.object("url", url));
            }
        }

        @Override
        public String homePageId() {
            return UtilDashboard.this.homePageId();
        }
    }
}
