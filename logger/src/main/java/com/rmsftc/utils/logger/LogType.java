package com.rmsftc.utils.logger;

/**
 * A typed label for a family of log events, used by {@link Logger} to
 * filter what reaches the sinks. The point is telemetry clutter: a
 * robot can have many verbose subsystems logging, and only the types
 * the user enables should show up on the driver station.
 *
 * <p>This is an interface, not an enum, so each library defines its own
 * types as an enum implementing it. The one method is
 * {@link #label()} (not {@code name()}: a Kotlin enum's {@code name}
 * property already occupies that JVM signature, so a Kotlin enum
 * could not implement it):
 *
 * <pre>
 * // Java:
 * public enum BAType implements LogType {
 *     CMD1, CMD2, FSM, TREES, DATAFLOW, ACTORS, GOAP, DSL, FTC;
 *     @Override public String label() { return name(); }
 * }
 * // Kotlin:
 * enum class BAType : LogType {
 *     CMD1, CMD2, FSM, TREES, DATAFLOW, ACTORS, GOAP, DSL, FTC;
 *     override fun label() = name
 * }
 *
 * Logger.debug(BAType.CMD1, "Scheduler", "ran " + command);
 * Logger.enableType(BAType.CMD1); // opt in to seeing it
 * </pre>
 *
 * <p>Filtering defaults (see {@link Logger}): only {@link #UTILITY} —
 * the type of every untagged log call — is enabled, plus every
 * {@link LogLevel#WARN} and {@link LogLevel#ERROR} event whatever its
 * type, so problems are never hidden. Verbose module types stay quiet
 * until {@link Logger#enableType(LogType)} (or
 * {@link Logger#setEnabledTypes(LogType[])}) opts them in.
 *
 * <p>Types are compared by equality, so use enum constants or other
 * singletons — a fresh instance per log call would never match the
 * instance that was enabled.
 */
public interface LogType {
    /** Short label for this type, shown by file/logcat sinks. */
    String label();

    /**
     * The default type: every log call that does not name a type is
     * {@code UTILITY}, and it is enabled by default. FTCUtils' own
     * internal logging is {@code UTILITY}.
     */
    LogType UTILITY = new LogType() {
        @Override
        public String label() {
            return "UTILITY";
        }

        @Override
        public String toString() {
            return "UTILITY";
        }
    };
}
