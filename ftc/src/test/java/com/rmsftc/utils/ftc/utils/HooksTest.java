package com.rmsftc.utils.ftc.utils;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;

import org.firstinspires.ftc.robotcore.external.Telemetry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class HooksTest {

    public static class UserOpMode extends OpMode {
        @Override public void init() { }
        @Override public void loop() { }
    }

    private static final Telemetry CUSTOM = (Telemetry) Proxy.newProxyInstance(
            Telemetry.class.getClassLoader(), new Class<?>[]{Telemetry.class},
            (proxy, method, args) -> null);

    // SDK objects need Android to construct; allocate them bare instead.
    private static <T> T allocate(Class<T> type) throws Exception {
        Field unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Object unsafe = unsafeField.get(null);
        return type.cast(unsafe.getClass().getMethod("allocateInstance", Class.class)
                .invoke(unsafe, type));
    }

    private static void set(Class<?> owner, Object target, String name, Object value)
            throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void install(OpMode active, String name) throws Exception {
        OpModeManagerImpl manager = allocate(OpModeManagerImpl.class);
        set(OpModeManagerImpl.class, manager, "activeOpMode", active);
        set(OpModeManagerImpl.class, manager, "activeOpModeName", name);
        set(Hooks.class, null, "opModeManager", manager);
    }

    @AfterEach
    void clear() throws Exception {
        set(Hooks.class, null, "opModeManager", null);
    }

    @Test
    void injectsIntoRunningUserOpMode() throws Exception {
        UserOpMode user = allocate(UserOpMode.class);
        install(user, "User");
        Hooks.injectCustomTelemetry(CUSTOM);
        assertSame(CUSTOM, user.telemetry);
    }

    @Test
    void doesNotInjectIntoIdleStopOpMode() throws Exception {
        OpModeManagerImpl.DefaultOpMode idle = allocate(OpModeManagerImpl.DefaultOpMode.class);
        install(idle, OpModeManagerImpl.DEFAULT_OP_MODE_NAME);
        Hooks.injectCustomTelemetry(CUSTOM);
        assertNull(idle.telemetry);
    }

    @Test
    void noEventLoopIsANoOp() {
        assertDoesNotThrow(() -> Hooks.injectCustomTelemetry(CUSTOM));
    }
}
