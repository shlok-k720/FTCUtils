package com.rmsftc.utils.health;

/**
 * How much a {@link HealthFault} matters. The severity is what turns
 * a fault into a system status: {@code CRITICAL} faults make the
 * robot {@link HealthStatus#FAIL} (do not run), {@code WARNING}
 * faults degrade it to {@link HealthStatus#WARN} (run, but look),
 * and {@code INFO} faults are recorded without degrading anything.
 */
public enum FaultSeverity {
    INFO,
    WARNING,
    CRITICAL;

    /** Higher is worse. */
    public int rank() {
        switch (this) {
            case CRITICAL:
                return 2;
            case WARNING:
                return 1;
            case INFO:
            default:
                return 0;
        }
    }

    public static FaultSeverity worst(FaultSeverity a, FaultSeverity b) {
        if (a == null) {
            return b == null ? INFO : b;
        }
        if (b == null) {
            return a;
        }
        return a.rank() >= b.rank() ? a : b;
    }

    /** The system status one active, unacknowledged fault implies. */
    public HealthStatus toHealthStatus() {
        switch (this) {
            case CRITICAL:
                return HealthStatus.FAIL;
            case WARNING:
                return HealthStatus.WARN;
            case INFO:
            default:
                return HealthStatus.PASS;
        }
    }
}
