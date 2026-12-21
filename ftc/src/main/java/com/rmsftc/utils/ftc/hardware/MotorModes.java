package com.rmsftc.utils.ftc.hardware;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The global registry for custom motor modes. The built-in modes are
 * {@link MotorMode#POWER} and {@link MotorMode#VELOCITY}:
 *
 * <pre>
 * MotorModes.register("HOLD", MotorMode.of("HOLD",
 *         (motor, dt) -&gt; 0.01 * (targetTicks - motor.getPosition())));
 * shooter.setMode("HOLD");   // resolved from this registry
 * </pre>
 *
 * <p>Names are exact (case-sensitive). {@code "POWER"} and
 * {@code "VELOCITY"} are reserved and cannot be registered over, so
 * {@link MotorEx#setPower} / {@link MotorEx#setVelocity} always mean the
 * same thing. Registering an existing custom name replaces it. For a
 * stateful custom mode, register per motor instead
 * ({@link MotorEx#registerMode(String, MotorMode)}); a globally
 * registered instance is shared by every motor that selects it.
 *
 * <p>The registry itself is synchronized; modes are still only ever
 * driven from each motor's loop thread.
 */
public final class MotorModes {
    private static final Map<String, MotorMode> REGISTRY = new LinkedHashMap<>();

    private MotorModes() {}

    /**
     * Registers a custom mode globally under {@code name} (replacing any
     * custom mode already registered under that name) and returns it.
     *
     * @throws IllegalArgumentException if the name is empty or reserved
     *         ({@code "POWER"} / {@code "VELOCITY"})
     */
    public static MotorMode register(String name, MotorMode mode) {
        checkRegistrable(name);
        Objects.requireNonNull(mode, "mode");
        synchronized (REGISTRY) {
            REGISTRY.put(name, mode);
        }
        return mode;
    }

    /**
     * The mode registered under {@code name}: a built-in or a custom mode.
     *
     * @throws IllegalArgumentException if no mode has that name
     */
    public static MotorMode get(String name) {
        Objects.requireNonNull(name, "name");
        if (MotorMode.POWER.name().equals(name)) return MotorMode.POWER;
        if (MotorMode.VELOCITY.name().equals(name)) return MotorMode.VELOCITY;
        if (MotorMode.POSITION.name().equals(name)) return MotorMode.POSITION;
        synchronized (REGISTRY) {
            MotorMode mode = REGISTRY.get(name);
            if (mode != null) return mode;
        }
        throw new IllegalArgumentException(
                "no motor mode named \"" + name + "\"; known modes: " + names());
    }

    /** Whether {@code name} resolves to a built-in or registered mode. */
    public static boolean isRegistered(String name) {
        if (name == null) return false;
        if (MotorMode.POWER.name().equals(name) || MotorMode.VELOCITY.name().equals(name) || MotorMode.POSITION.name().equals(name)) return true;
        synchronized (REGISTRY) {
            return REGISTRY.containsKey(name);
        }
    }

    /** Removes a custom mode. Built-ins cannot be removed. Returns whether one was removed. */
    public static boolean unregister(String name) {
        if (name == null || MotorMode.POWER.name().equals(name) || MotorMode.VELOCITY.name().equals(name) || MotorMode.POSITION.name().equals(name)) {
            return false;
        }
        synchronized (REGISTRY) {
            return REGISTRY.remove(name) != null;
        }
    }

    /** All resolvable names: {@code POWER}, {@code VELOCITY}, then custom names in registration order. */
    public static Set<String> names() {
        Set<String> names = new LinkedHashSet<>();
        names.add(MotorMode.POWER.name());
        names.add(MotorMode.VELOCITY.name());
        names.add(MotorMode.POSITION.name());
        synchronized (REGISTRY) {
            names.addAll(REGISTRY.keySet());
        }
        return Collections.unmodifiableSet(names);
    }

    static void checkRegistrable(String name) {
        Objects.requireNonNull(name, "name");
        if (name.isEmpty()) {
            throw new IllegalArgumentException("motor mode name must not be empty");
        }
        if (MotorMode.POWER.name().equals(name) || MotorMode.VELOCITY.name().equals(name) || MotorMode.POSITION.name().equals(name)) {
            throw new IllegalArgumentException(
                    "\"" + name + "\" is a built-in motor mode and cannot be registered over");
        }
    }
}
