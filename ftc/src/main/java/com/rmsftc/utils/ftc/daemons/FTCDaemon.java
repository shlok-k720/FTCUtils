package com.rmsftc.utils.ftc.daemons;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The old daemon registration annotation.
 *
 * @deprecated Annotation scanning is gone: nothing registers or ticks
 * {@code @FTCDaemon} methods anymore (the scanner now only warns that it
 * saw one). Register explicitly instead:
 * {@code Daemons.register("name", ctx -> { ... })} and
 * {@code Daemons.start()}. Kept one release so annotated code still
 * compiles while it migrates.
 */
@Deprecated
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface FTCDaemon {
    String name() default "";
}
