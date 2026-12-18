package com.rmsftc.utils.ftc.dashboard;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigRegistryTest {

    enum Mode {
        AUTO, TELEOP
    }

    static class StaticConfig {
        @DashboardConfig(group = "Shooter", min = 0, max = 6000)
        static double targetRpm = 3200;

        @DashboardConfig(group = "Shooter", value = "mode")
        static Mode currentMode = Mode.AUTO;

        @DashboardConfig
        static boolean enabled = true;

        @DashboardConfig(group = "Shooter")
        static final double fixed = 1.0; // final: must be skipped

        static double notAnnotated = 2.0;
    }

    static class InstanceConfig {
        @DashboardConfig(group = "Drive", min = -1, max = 1)
        double power = 0.5;

        @DashboardConfig(group = "Drive")
        String label = "front";

        @DashboardConfig(group = "Drive")
        static double staticField = 3.0; // scanInstance must skip statics
    }

    @Test
    void explicitRegistrationAndClamping() {
        double[] rpm = {3200};
        ConfigRegistry registry = new ConfigRegistry()
                .registerDouble("Shooter", "targetRpm", () -> rpm[0], v -> rpm[0] = v, 0, 6000);

        assertTrue(registry.setValue("Shooter", "targetRpm", "4500"));
        assertEquals(4500, rpm[0], 1e-9);

        // Above max clamps instead of rejecting.
        assertTrue(registry.setValue("Shooter", "targetRpm", "99999"));
        assertEquals(6000, rpm[0], 1e-9);

        assertFalse(registry.setValue("Shooter", "missing", "1"));
        assertThrows(IllegalArgumentException.class,
                () -> registry.setValue("Shooter", "targetRpm", "fast"));
    }

    @Test
    void typedConvenienceRegistration() {
        int[] count = {1};
        boolean[] flag = {false};
        String[] name = {"a"};
        ConfigRegistry registry = new ConfigRegistry()
                .registerInt("G", "count", () -> count[0], v -> count[0] = v)
                .registerBoolean("G", "flag", () -> flag[0], v -> flag[0] = v)
                .registerString("G", "name", () -> name[0], v -> name[0] = v);

        // Integer fields accept a decimal point (sliders / JSON numbers).
        assertTrue(registry.setValue("G", "count", "7.0"));
        assertEquals(7, count[0]);
        assertTrue(registry.setValue("G", "flag", "yes"));
        assertTrue(flag[0]);
        assertTrue(registry.setValue("G", "name", "hello world"));
        assertEquals("hello world", name[0]);
        assertThrows(IllegalArgumentException.class,
                () -> registry.setValue("G", "flag", "maybe"));
    }

    @Test
    void scanStaticFields() {
        StaticConfig.targetRpm = 3200;
        StaticConfig.currentMode = Mode.AUTO;
        ConfigRegistry registry = new ConfigRegistry().scan(StaticConfig.class);

        assertEquals(3, registry.size()); // final + unannotated skipped
        assertNull(registry.find("Shooter", "fixed"));

        assertTrue(registry.setValue("Shooter", "targetRpm", "-50"));
        assertEquals(0, StaticConfig.targetRpm, 1e-9); // clamped to min

        // Enum names match case-insensitively; annotation value() renames.
        assertTrue(registry.setValue("Shooter", "mode", "teleop"));
        assertEquals(Mode.TELEOP, StaticConfig.currentMode);
        assertThrows(IllegalArgumentException.class,
                () -> registry.setValue("Shooter", "mode", "PARK"));

        // Default group is "Config", default name is the field name.
        assertTrue(registry.setValue("Config", "enabled", "false"));
        assertFalse(StaticConfig.enabled);
    }

    @Test
    void scanInstanceFields() {
        InstanceConfig config = new InstanceConfig();
        ConfigRegistry registry = new ConfigRegistry().scanInstance(config);

        assertEquals(2, registry.size()); // static field skipped
        assertTrue(registry.setValue("Drive", "power", "2"));
        assertEquals(1, config.power, 1e-9); // clamped to max
        assertTrue(registry.setValue("Drive", "label", "back"));
        assertEquals("back", config.label);
    }

    @Test
    void reRegisteringReplacesAndFindByName() {
        double[] value = {1};
        ConfigRegistry registry = new ConfigRegistry()
                .registerDouble("G", "x", () -> value[0], v -> value[0] = v)
                .registerDouble("G", "x", () -> value[0] * 10, v -> value[0] = v / 10);
        assertEquals(1, registry.size());
        assertEquals(10.0, registry.findByName("x").get());
        assertNull(registry.findByName("nope"));
    }

    @Test
    void toJsonIsGroupedWithTypesAndOptions() {
        StaticConfig.targetRpm = 3200;
        StaticConfig.currentMode = Mode.AUTO;
        String json = new ConfigRegistry().scan(StaticConfig.class).toJson();

        assertTrue(json.startsWith("{\"groups\":{"), json);
        assertTrue(json.contains("\"Shooter\":["), json);
        assertTrue(json.contains(
                "{\"name\":\"targetRpm\",\"type\":\"double\",\"value\":3200,\"min\":0,\"max\":6000}"),
                json);
        assertTrue(json.contains("\"type\":\"enum\""), json);
        assertTrue(json.contains("\"value\":\"AUTO\""), json);
        assertTrue(json.contains("\"options\":[\"AUTO\",\"TELEOP\"]"), json);
        assertTrue(json.contains("\"Config\":["), json);
    }

    @Test
    void unsafeLongQuotedInJsonSafeLongBare() {
        assertEquals("42", ConfigRegistry.valueJson(42L));
        assertEquals("9007199254740991",
                ConfigRegistry.valueJson(9007199254740991L));
        // Past the JS safe-integer range: quoted so the browser
        // cannot round it on parse / save.
        assertEquals("\"9007199254740993\"",
                ConfigRegistry.valueJson(9007199254740993L));
        assertEquals("\"-9007199254740993\"",
                ConfigRegistry.valueJson(-9007199254740993L));
        assertEquals("\"" + Long.MIN_VALUE + "\"",
                ConfigRegistry.valueJson(Long.MIN_VALUE));
    }
}
