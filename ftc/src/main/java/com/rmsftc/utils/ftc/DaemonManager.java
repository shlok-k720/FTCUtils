package com.rmsftc.utils.ftc;

import com.aventrix.jnanoid.jnanoid.NanoIdUtils;
import com.rmsftc.utils.ftc.daemons.Daemon;
import com.rmsftc.utils.ftc.daemons.DaemonContext;
import com.rmsftc.utils.ftc.daemons.Daemons;
import com.rmsftc.utils.ftc.daemons.FTCDaemon;
import com.rmsftc.utils.logger.Logger;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import dev.frozenmilk.sinister.Scanner;
import dev.frozenmilk.sinister.targeting.NarrowSearch;
import dev.frozenmilk.sinister.targeting.SearchTarget;
import dev.frozenmilk.util.graph.Graph;
import dev.frozenmilk.util.graph.rule.AdjacencyRule;

/**
 * The old scanned-daemon registry.
 *
 * @deprecated Daemons are no longer scanned from {@link FTCDaemon}
 * annotations and are no longer ticked by manual iteration. Register with
 * {@link Daemons#register(Daemon)} and let {@link Daemons#start()} own the
 * ticking thread. This shim remains one release so old code compiles:
 * {@link #unmodifiable()} snapshots the currently registered daemons, and
 * calling {@code execute()} on them is a guarded no-op (the daemon thread
 * ticks them; manual iteration would double-tick). The scanner
 * ({@link DaemonFinder}) registers nothing and only warns about
 * {@code @FTCDaemon} methods it sees.
 */
@Deprecated
public final class DaemonManager {
    private static final AtomicBoolean WARNED_MANUAL_EXECUTE = new AtomicBoolean();

    private DaemonManager() {
    }

    /**
     * Snapshot of the daemons currently registered with {@link Daemons}.
     * Ids are regenerated per snapshot; do not store them.
     */
    public static List<RegisteredDaemon> unmodifiable() {
        List<RegisteredDaemon> snapshot = new ArrayList<>();
        for (Daemon daemon : Daemons.registered()) {
            snapshot.add(new RegisteredDaemon(daemon.name(), daemon));
        }
        return Collections.unmodifiableList(snapshot);
    }

    public static RegisteredDaemon getDaemon(String id) {
        for (RegisteredDaemon daemon : unmodifiable()) {
            if (daemon.id.equals(id)) {
                return daemon;
            }
        }
        return null;
    }

    public static class RegisteredDaemon {
        public final String name;
        public final String id;
        public final Daemon daemon;

        public RegisteredDaemon(String name, Daemon realDaemon) {
            this.name = name;
            this.id = nanoId();
            this.daemon = new Daemon() {
                @Override public void tick(DaemonContext context) {
                    if (Daemons.isRunning()) {
                        warnManual();
                        return;
                    }
                    realDaemon.tick(context);
                }

                @Override @Deprecated public void execute() {
                    // Guarded no-op: Daemons' thread ticks registered
                    // daemons. The old pattern — iterating this registry in
                    // the OpMode loop and calling execute() — would
                    // double-tick every daemon.
                    warnManual();
                }

                @Override public String name() {
                    return name;
                }
            };
        }

        /**
         * @deprecated The reflective registration path is gone; this wraps
         * the method as a daemon but registers nothing. Use
         * {@link Daemons#register(String, java.util.function.Consumer)}.
         */
        @Deprecated
        public RegisteredDaemon(String name, Method method) {
            this(name, new Daemon() {
                @Override public void tick(DaemonContext context) {
                    try {
                        method.setAccessible(true);
                        method.invoke(null);
                    } catch (ReflectiveOperationException e) {
                        Logger.error("com.rmsftc.utils: Daemon",
                                "daemon '" + name + "' (" + method.getDeclaringClass().getName()
                                        + "." + method.getName() + ") threw",
                                e.getCause() != null ? e.getCause() : e);
                        throw new RuntimeException(e);
                    }
                }

                @Override public String name() {
                    return name;
                }
            });
        }

        private static void warnManual() {
            if (WARNED_MANUAL_EXECUTE.compareAndSet(false, true)) {
                Logger.warn("com.rmsftc.utils: DaemonManager",
                        "manual daemon iteration (DaemonManager/unmodifiable/execute) is "
                                + "deprecated and does not tick anything; Daemons.start() "
                                + "owns ticking on its background thread");
            }
        }

        private static String nanoId() {
            return NanoIdUtils.randomNanoId(
                    NanoIdUtils.DEFAULT_NUMBER_GENERATOR, NanoIdUtils.DEFAULT_ALPHABET, 6);
        }
    }

    /**
     * The old Sinister scanner. It registers nothing now; it only warns
     * about {@code @FTCDaemon} methods so unmigrated code is visible in
     * logs instead of silently never running.
     *
     * @deprecated Annotation scanning is removed; see {@link Daemons}.
     */
    @Deprecated
    public static class DaemonFinder implements Scanner {
        public static final DaemonFinder INSTANCE = new DaemonFinder();
        private final SearchTarget searchTarget = new NarrowSearch();

        @Override
        public AdjacencyRule<Scanner, Graph<Scanner>> getLoadAdjacencyRule() {
            return Scanner.INDEPENDENT();
        }

        @Override
        public AdjacencyRule<Scanner, Graph<Scanner>> getUnloadAdjacencyRule() {
            return Scanner.INDEPENDENT();
        }

        @Override
        public SearchTarget getTargets() {
            return searchTarget;
        }

        @Override
        public void scan(ClassLoader classLoader, Class<?> aClass) {
            try {
                for (Method method : aClass.getDeclaredMethods()) {
                    if (method.isAnnotationPresent(FTCDaemon.class)) {
                        Logger.warn("com.rmsftc.utils: DaemonManager",
                                "@FTCDaemon on " + aClass.getCanonicalName() + "."
                                        + method.getName() + " is ignored: annotation "
                                        + "scanning was removed. Register explicitly with "
                                        + "Daemons.register(...) and Daemons.start().");
                    }
                }
            } catch (Throwable ignored) {
                // Scanning must never break class loading; a class whose
                // methods cannot be inspected simply gets no warning.
            }
        }

        @Override
        public void unload(ClassLoader classLoader, Class<?> aClass) {
        }

        @Override
        public void beforeUnload(ClassLoader loader) {
        }
    }
}
