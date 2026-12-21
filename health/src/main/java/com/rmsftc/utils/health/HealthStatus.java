package com.rmsftc.utils.health;

/**
 * The verdict of one check, one monitor, or a whole system.
 *
 * <p>Severity order for {@link #worst(HealthStatus, HealthStatus)}:
 * {@code FAIL} beats {@code WARN} beats {@code UNKNOWN} beats
 * {@code PASS}. {@code SKIPPED} is not a verdict at all — a disabled
 * check neither helps nor hurts, so {@code worst} ignores it (two
 * skipped inputs stay {@code SKIPPED}; a report of nothing but
 * skipped checks reads as {@code UNKNOWN}, because nothing was
 * actually verified).
 */
public enum HealthStatus {
    PASS,
    WARN,
    FAIL,
    /** No reading yet, or the reading could not be taken. */
    UNKNOWN,
    /** Deliberately not run (disabled check). */
    SKIPPED;

    /** Higher is worse; {@code SKIPPED} ranks below everything. */
    public int severityRank() {
        switch (this) {
            case FAIL:
                return 3;
            case WARN:
                return 2;
            case UNKNOWN:
                return 1;
            case PASS:
                return 0;
            case SKIPPED:
            default:
                return -1;
        }
    }

    /** The worse of two statuses; {@code SKIPPED} never wins. */
    public static HealthStatus worst(HealthStatus a, HealthStatus b) {
        if (a == null) {
            return b == null ? UNKNOWN : b;
        }
        if (b == null) {
            return a;
        }
        return a.severityRank() >= b.severityRank() ? a : b;
    }

    /** The worst of several statuses; empty input is {@code UNKNOWN}. */
    public static HealthStatus worstOf(Iterable<HealthStatus> statuses) {
        HealthStatus worst = null;
        if (statuses != null) {
            for (HealthStatus status : statuses) {
                worst = worst == null ? status : worst(worst, status);
            }
        }
        return worst == null ? UNKNOWN : worst;
    }

    public boolean isPass() {
        return this == PASS;
    }

    /** True for {@code WARN} and {@code FAIL} — a human should look. */
    public boolean isProblem() {
        return this == WARN || this == FAIL;
    }

    /** True when this status is at least as bad as {@code other}. */
    public boolean isAtLeast(HealthStatus other) {
        return other != null && severityRank() >= other.severityRank();
    }
}
