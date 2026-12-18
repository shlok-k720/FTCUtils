package com.rmsftc.utils.ftc.dashboard;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a field as a dashboard-editable config value.
 *
 * <p>Register annotated fields with {@link ConfigRegistry#scan(Class[])}
 * (static fields) or {@link ConfigRegistry#scanInstance(Object)}
 * (instance fields). Example:
 *
 * <pre>{@code
 * public class Shooter {
 *     @DashboardConfig(group = "Shooter", min = 0, max = 6000)
 *     public static double targetRpm = 3200;
 * }
 * // ConfigRegistry registry = new ConfigRegistry().scan(Shooter.class);
 * }</pre>
 *
 * <p>Supported field types: {@code double}, {@code float}, {@code int},
 * {@code long}, {@code short}, {@code byte}, {@code boolean},
 * {@code char}, {@link String}, and any enum. {@code final} fields and
 * unsupported types are skipped by the scan (with a log warning) because
 * the dashboard could not write them back. Private fields work.
 *
 * <p>Unlike FTC Dashboard's {@code @Config}, nothing is discovered
 * automatically: the field only appears after
 * {@code dashboard.config().scan(MyClass.class)} (static fields) or
 * {@code scanInstance(obj)} (instance fields). Scanning the wrong one
 * registers nothing — check {@code dashboard.config().size()} if a value
 * does not show up. In Kotlin, scanned fields must be real Java fields:
 * a {@code companion object} property needs {@code @JvmField} (and
 * {@code scan} on the outer class), or use {@code scanInstance} on an
 * instance.
 *
 * <p>Edits are written from a server thread while your OpMode loop reads
 * the field, so declare tuned fields {@code volatile}. Edits are in
 * memory only — not saved to disk or back into your code.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface DashboardConfig {

    /**
     * Display <em>name</em> (not the group!). Empty (the default) means
     * "use the field name". Writing {@code @DashboardConfig("Shooter")}
     * renames the value to "Shooter" under the default group — to group
     * fields, write {@code @DashboardConfig(group = "Shooter")}.
     */
    String value() default "";

    /** Group the value is shown under on the dashboard. */
    String group() default "Config";

    /**
     * Smallest allowed value for numeric fields; edits are clamped to it.
     * {@link Double#NaN} (the default) means no lower bound.
     */
    double min() default Double.NaN;

    /**
     * Largest allowed value for numeric fields; edits are clamped to it.
     * {@link Double#NaN} (the default) means no upper bound.
     */
    double max() default Double.NaN;
}
