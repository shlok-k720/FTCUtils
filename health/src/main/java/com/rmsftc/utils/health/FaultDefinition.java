package com.rmsftc.utils.health;

import java.util.Objects;

/**
 * What a fault code means, registered once so raise sites stay
 * one-liners: the code ({@code "shooter-jam"}), its severity, which
 * subsystem owns it, and a description a pit crew member can act on.
 *
 * <pre>
 * faults.register(FaultDefinition.of("shooter-jam", FaultSeverity.CRITICAL,
 *         "shooter", "Ball stuck at the ramp; clear it before running"));
 * // anywhere later:
 * faults.raise("shooter-jam", "velocity 0 at power 0.8");
 * </pre>
 *
 * <p>Registering is optional — raising an unregistered code works
 * and defaults to {@link FaultSeverity#WARNING} — but registered
 * faults display their description/source on the dashboard and keep
 * severity choices in one place instead of at every raise site.
 */
public final class FaultDefinition {
    private final String code;
    private final FaultSeverity severity;
    private final String source;
    private final String description;

    public FaultDefinition(String code, FaultSeverity severity,
                           String source, String description) {
        this.code = Objects.requireNonNull(code, "code");
        if (code.trim().isEmpty()) {
            throw new IllegalArgumentException("fault code must not be blank");
        }
        this.severity = severity == null ? FaultSeverity.WARNING : severity;
        this.source = source == null ? "" : source;
        this.description = description == null ? "" : description;
    }

    public static FaultDefinition of(String code, FaultSeverity severity) {
        return new FaultDefinition(code, severity, "", "");
    }

    public static FaultDefinition of(String code, FaultSeverity severity,
                                     String source, String description) {
        return new FaultDefinition(code, severity, source, description);
    }

    public String getCode() {
        return code;
    }

    public FaultSeverity getSeverity() {
        return severity;
    }

    /** Owning subsystem, e.g. {@code "shooter"}; may be empty. */
    public String getSource() {
        return source;
    }

    /** What it means / what to do; may be empty. */
    public String getDescription() {
        return description;
    }

    @Override
    public String toString() {
        return code + " (" + severity + ")";
    }
}
