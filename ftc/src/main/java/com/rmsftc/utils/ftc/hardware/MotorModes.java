package com.rmsftc.utils.ftc.hardware;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The built-in {@link MotorMode}s — {@link #POWER} and {@link #VELOCITY} —
 * plus a global registry for custom modes:
 *
 * <pre>
 * MotorModes.register("HOLD", MotorModes.of("HOLD",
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
    /** Raw power is the target from {@link MotorEx#setPower(double)}. */
    public static final MotorMode POWER = new MotorMode() {
        @Override public double computePower(MotorEx motor, double dtSeconds) {
            return motor.getTargetPower();
        }
        @Override public String name() { return "POWER"; }
        @Override public String toString() { return "MotorModes.POWER"; }
    };

    /**
     * Raw power is the motor's velocity {@code Controller} (PIDF + SVA
     * feedforward from its {@code VelocityConfig}, or a controller set with
     * {@link MotorEx#setVelocityController}) evaluated at the target
     * velocity against the encoder-measured velocity, with the loop dt.
     * Entering this mode resets the controller, so integral/derivative
     * state never carries across a mode switch.
     */
    public static final MotorMode VELOCITY = new MotorMode() {
        @Override public double computePower(MotorEx motor, double dtSeconds) {
            double target = motor.getTargetVelocity();
            double max = motor.getVelocityConfig().maxVelocity.get();
            if (Double.isFinite(max) && max >= 0.0) {
                target = Math.max(-max, Math.min(max, target));
            }
            return motor.getVelocityController()
                    .evaluate(target, motor.getVelocity(), dtSeconds);
        }
        @Override public String name() { return "VELOCITY"; }
        @Override public void onEnter(MotorEx motor) {
            motor.getVelocityController().reset();
        }
        @Override public String toString() { return "MotorModes.VELOCITY"; }
    };

    private static final Map<String, MotorMode> REGISTRY = new LinkedHashMap<>();

    private MotorModes() {}

    /** Wraps a lambda (or any mode) with a name, keeping its enter/exit hooks. */
    public static MotorMode of(String name, MotorMode mode) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(mode, "mode");
        return new MotorMode() {
            @Override public double computePower(MotorEx motor, double dtSeconds) {
                return mode.computePower(motor, dtSeconds);
            }
            @Override public String name() { return name; }
            @Override public void onEnter(MotorEx motor) { mode.onEnter(motor); }
            @Override public void onExit(MotorEx motor) { mode.onExit(motor); }
            @Override public String toString() { return "MotorMode[" + name + "]"; }
        };
    }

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
        if (POWER.name().equals(name)) return POWER;
        if (VELOCITY.name().equals(name)) return VELOCITY;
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
        if (POWER.name().equals(name) || VELOCITY.name().equals(name)) return true;
        synchronized (REGISTRY) {
            return REGISTRY.containsKey(name);
        }
    }

    /** Removes a custom mode. Built-ins cannot be removed. Returns whether one was removed. */
    public static boolean unregister(String name) {
        if (name == null || POWER.name().equals(name) || VELOCITY.name().equals(name)) {
            return false;
        }
        synchronized (REGISTRY) {
            return REGISTRY.remove(name) != null;
        }
    }

    /** All resolvable names: {@code POWER}, {@code VELOCITY}, then custom names in registration order. */
    public static Set<String> names() {
        Set<String> names = new LinkedHashSet<>();
        names.add(POWER.name());
        names.add(VELOCITY.name());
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
        if (POWER.name().equals(name) || VELOCITY.name().equals(name)) {
            throw new IllegalArgumentException(
                    "\"" + name + "\" is a built-in motor mode and cannot be registered over");
        }
    }
}
