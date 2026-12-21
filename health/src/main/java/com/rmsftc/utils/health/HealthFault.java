package com.rmsftc.utils.health;

import java.util.Locale;

/**
 * An immutable snapshot of one fault in a
 * {@link HealthFaultRegistry}: code, severity, source, the latest
 * detail, how many times it has been raised, whether it is active
 * right now, and whether a human has acknowledged it.
 *
 * <p>Timestamps are clock nanos from the registry's clock (the
 * shared core {@code Clock} by default), so durations are exact in
 * tests with a fake clock. {@code 0} means "never" for the cleared /
 * active-since stamps.
 */
public final class HealthFault {
    private final String code;
    private final FaultSeverity severity;
    private final String source;
    private final String description;
    private final String detail;
    private final boolean active;
    private final boolean acknowledged;
    private final long count;
    private final long firstRaisedNanos;
    private final long lastRaisedNanos;
    private final long activeSinceNanos;
    private final long lastClearedNanos;

    HealthFault(String code, FaultSeverity severity, String source,
                String description, String detail, boolean active,
                boolean acknowledged, long count, long firstRaisedNanos,
                long lastRaisedNanos, long activeSinceNanos, long lastClearedNanos) {
        this.code = code;
        this.severity = severity;
        this.source = source;
        this.description = description;
        this.detail = detail;
        this.active = active;
        this.acknowledged = acknowledged;
        this.count = count;
        this.firstRaisedNanos = firstRaisedNanos;
        this.lastRaisedNanos = lastRaisedNanos;
        this.activeSinceNanos = activeSinceNanos;
        this.lastClearedNanos = lastClearedNanos;
    }

    public String getCode() {
        return code;
    }

    public FaultSeverity getSeverity() {
        return severity;
    }

    public String getSource() {
        return source;
    }

    public String getDescription() {
        return description;
    }

    /** Detail from the most recent raise, or null when none was given. */
    public String getDetail() {
        return detail;
    }

    public boolean isActive() {
        return active;
    }

    /**
     * A human has seen this active fault. Acknowledged faults still
     * show everywhere, but count one severity step lower toward the
     * system status (see {@link #effectiveStatus()}).
     */
    public boolean isAcknowledged() {
        return acknowledged;
    }

    /** How many times this fault has been raised, ever. */
    public long getCount() {
        return count;
    }

    public long getFirstRaisedNanos() {
        return firstRaisedNanos;
    }

    public long getLastRaisedNanos() {
        return lastRaisedNanos;
    }

    /** When the current activation began, 0 when not active. */
    public long getActiveSinceNanos() {
        return activeSinceNanos;
    }

    /** When it last cleared, 0 when it never has. */
    public long getLastClearedNanos() {
        return lastClearedNanos;
    }

    /** How long the current activation has lasted, in seconds. */
    public double activeSeconds(long nowNanos) {
        if (!active || activeSinceNanos == 0) {
            return 0;
        }
        return Math.max(0, nowNanos - activeSinceNanos) / 1_000_000_000.0;
    }

    /**
     * This fault's contribution to the system status: cleared faults
     * contribute {@code PASS}; acknowledged faults count one step
     * lower than their severity (critical → warn, warning → pass).
     */
    public HealthStatus effectiveStatus() {
        if (!active) {
            return HealthStatus.PASS;
        }
        if (!acknowledged) {
            return severity.toHealthStatus();
        }
        switch (severity) {
            case CRITICAL:
                return HealthStatus.WARN;
            case WARNING:
            case INFO:
            default:
                return HealthStatus.PASS;
        }
    }

    /** One telemetry-ready line: {@code "CRITICAL shooter-jam x3 — ball stuck"}. */
    public String line() {
        StringBuilder out = new StringBuilder();
        out.append(severity.name()).append(' ').append(code)
                .append(" x").append(count);
        if (!active) {
            out.append(" (cleared)");
        } else if (acknowledged) {
            out.append(" (acknowledged)");
        }
        String text = detail != null && !detail.isEmpty() ? detail : description;
        if (text != null && !text.isEmpty()) {
            out.append(" — ").append(text);
        }
        return out.toString();
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "%s", line());
    }
}
