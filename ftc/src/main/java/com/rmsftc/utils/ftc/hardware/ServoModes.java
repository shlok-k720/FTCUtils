package com.rmsftc.utils.ftc.hardware;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Global registry for custom servo modes, mirroring {@link MotorModes}.
 * Built-ins {@code STANDARD}, {@code CONTINUOUS}, {@code POSITION}, {@code VELOCITY} are
 * reserved. Stateful custom modes should register per servo
 * ({@link ServoEx#registerMode}); a global instance is shared.
 */
public final class ServoModes {
    private static final Map<String, ServoMode> REGISTRY = new LinkedHashMap<>();
    private static final ServoMode[] BUILTINS =
            {ServoMode.STANDARD, ServoMode.CONTINUOUS, ServoMode.POSITION, ServoMode.VELOCITY};

    private ServoModes() {}

    public static ServoMode register(String name, ServoMode mode) {
        checkRegistrable(name);
        Objects.requireNonNull(mode, "mode");
        synchronized (REGISTRY) { REGISTRY.put(name, mode); }
        return mode;
    }

    public static ServoMode get(String name) {
        Objects.requireNonNull(name, "name");
        for (ServoMode builtin : BUILTINS) {
            if (builtin.name().equals(name)) return builtin;
        }
        synchronized (REGISTRY) {
            ServoMode mode = REGISTRY.get(name);
            if (mode != null) return mode;
        }
        throw new IllegalArgumentException(
                "no servo mode named \"" + name + "\"; known modes: " + names());
    }

    public static boolean isRegistered(String name) {
        if (name == null) return false;
        for (ServoMode builtin : BUILTINS) {
            if (builtin.name().equals(name)) return true;
        }
        synchronized (REGISTRY) { return REGISTRY.containsKey(name); }
    }

    public static boolean unregister(String name) {
        if (name == null) return false;
        for (ServoMode builtin : BUILTINS) {
            if (builtin.name().equals(name)) return false;
        }
        synchronized (REGISTRY) { return REGISTRY.remove(name) != null; }
    }

    public static Set<String> names() {
        Set<String> names = new LinkedHashSet<>();
        for (ServoMode builtin : BUILTINS) names.add(builtin.name());
        synchronized (REGISTRY) { names.addAll(REGISTRY.keySet()); }
        return Collections.unmodifiableSet(names);
    }

    static void checkRegistrable(String name) {
        Objects.requireNonNull(name, "name");
        if (name.isEmpty()) {
            throw new IllegalArgumentException("servo mode name must not be empty");
        }
        for (ServoMode builtin : BUILTINS) {
            if (builtin.name().equals(name)) {
                throw new IllegalArgumentException(
                        "\"" + name + "\" is a built-in servo mode and cannot be registered over");
            }
        }
    }
}
