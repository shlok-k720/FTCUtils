package com.rmsftc.utils.ftc;

import com.aventrix.jnanoid.jnanoid.NanoIdUtils;
import com.rmsftc.utils.ftc.daemons.Daemon;
import com.rmsftc.utils.ftc.daemons.FTCDaemon;
import com.rmsftc.utils.logger.Logger;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import dev.frozenmilk.sinister.Scanner;
import dev.frozenmilk.sinister.targeting.NarrowSearch;
import dev.frozenmilk.sinister.targeting.SearchTarget;
import dev.frozenmilk.util.graph.Graph;
import dev.frozenmilk.util.graph.rule.AdjacencyRule;

/**
 * Registry of {@link FTCDaemon} methods found by the Sloth scanner.
 *
 * <p>Ordering: {@link #unmodifiable()} returns daemons in scan order
 * (Sloth scan order × {@code Class.getDeclaredMethods()} order), which is
 * unspecified and can change between runs — there is no priority API.
 * Consumers that need a deterministic order (e.g. FTChimera's Robot) must
 * sort by name themselves. Registration is not deduplicated: scanning a
 * class twice registers its daemons twice.
 */
public final class DaemonManager {
    static final List<RegisteredDaemon> daemons = new ArrayList<>();
    static final Map<ClassLoader, List<RegisteredDaemon>> byLoader = new HashMap<>();

    public static List<RegisteredDaemon> unmodifiable() {
        return Collections.unmodifiableList(daemons);
    }

    public static RegisteredDaemon getDaemon(String id) {
        return daemons.stream()
                .filter(daemon -> daemon.id.equals(id))
                .findFirst()
                .orElse(null);
    }



    public static class RegisteredDaemon {
        public final String name;
        public final String id;
        public final Daemon daemon;
        public RegisteredDaemon(String name, Method method) {
            this.name = name;
            this.id = nanoId();
            this.daemon = () -> {
                try {
                    method.invoke(null);
                } catch (IllegalAccessException | InvocationTargetException e) {
                    // Name the daemon: a bare wrapped stack trace does
                    // not say which of the registered daemons died.
                    Throwable cause = e instanceof InvocationTargetException
                            && e.getCause() != null ? e.getCause() : e;
                    Logger.error("com.rmsftc.utils: Daemon",
                            "daemon '" + name + "' (" + method.getDeclaringClass().getName()
                                    + "." + method.getName() + ") threw", cause);
                    throw new RuntimeException(e);
                }
            };
        }

        private static String nanoId() {
            return com.aventrix.jnanoid.jnanoid.NanoIdUtils.randomNanoId(
                    NanoIdUtils.DEFAULT_NUMBER_GENERATOR, NanoIdUtils.DEFAULT_ALPHABET, 6
            );
        }
    }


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
            List<Method> methods = Arrays.stream(aClass.getDeclaredMethods())
                    .filter(m -> m.isAnnotationPresent(FTCDaemon.class))
                    .collect(Collectors.toList());
            for (Method factory : methods) {
                // Log before throwing: scanner failures are easy to
                // miss, and a rejected daemon otherwise just never runs.
                if (!Modifier.isStatic(factory.getModifiers()))
                    throw reject(aClass, factory, "is not static");
                if (factory.getParameterCount() != 0)
                    throw reject(aClass, factory,
                            "has " + factory.getParameterCount() + " parameters instead of 0");
                Class<?> returnType = factory.getReturnType();
                if (returnType != Void.TYPE && returnType != Void.class)
                    throw reject(aClass, factory,
                            "returns " + returnType.getCanonicalName() + " instead of void");
                factory.setAccessible(true);
                FTCDaemon annotation = factory.getAnnotation(FTCDaemon.class);
                String name;
                if (!annotation.name().isEmpty()) {
                    name = annotation.name();
                } else {
                    name = factory.getName();
                }
                RegisteredDaemon registered = new RegisteredDaemon(name, factory);
                byLoader.computeIfAbsent(classLoader, (unused) -> new ArrayList<>()).add(registered);
                daemons.add(registered);
                Logger.info("com.rmsftc.utils: Daemon",
                        "registered daemon '" + name + "' ("
                                + aClass.getCanonicalName() + "." + factory.getName() + ")");
            }
        }

        private static IllegalArgumentException reject(
                Class<?> aClass, Method factory, String problem) {
            String message = String.format(
                    "Method %s.%s is annotated with @FTCDaemon, but %s.",
                    aClass.getCanonicalName(), factory.getName(), problem);
            Logger.error("com.rmsftc.utils: Daemon", message);
            return new IllegalArgumentException(message);
        }

        @Override
        public void unload(ClassLoader classLoader, Class<?> aClass) {

        }


        @Override
        public void beforeUnload(ClassLoader loader) {
            List<RegisteredDaemon> registeredDaemons = byLoader.get(loader);
            if (registeredDaemons != null) {
                daemons.removeAll(registeredDaemons);
                byLoader.remove(loader);
                Logger.debug("com.rmsftc.utils: Daemon",
                        () -> "unloaded " + registeredDaemons.size() + " daemon(s)");
            }
        }
    }
}
