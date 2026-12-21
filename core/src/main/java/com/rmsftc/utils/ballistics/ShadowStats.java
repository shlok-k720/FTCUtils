package com.rmsftc.utils.ballistics;

import java.util.Locale;

/**
 * Running tally of shadow-mode comparisons since construction or
 * the last {@link ShadowShooter#resetStats()}: the evidence you
 * read after a practice session to decide whether the solver has
 * earned driving. Immutable snapshot.
 *
 * <p>Mean/max absolute deltas cover only comparisons where that
 * delta existed (a NaN current field contributes nothing). Means
 * are {@code NaN} before the first such comparison.
 */
public final class ShadowStats {

    private final long comparisons;
    private final long matches;
    private final long infeasible;
    private final double meanAbsVelocityDeltaInchesPerSecond;
    private final double maxAbsVelocityDeltaInchesPerSecond;
    private final double meanAbsHeadingDeltaDegrees;
    private final double maxAbsHeadingDeltaDegrees;

    ShadowStats(long comparisons, long matches, long infeasible,
                double meanAbsVelocityDeltaInchesPerSecond,
                double maxAbsVelocityDeltaInchesPerSecond,
                double meanAbsHeadingDeltaDegrees,
                double maxAbsHeadingDeltaDegrees) {
        this.comparisons = comparisons;
        this.matches = matches;
        this.infeasible = infeasible;
        this.meanAbsVelocityDeltaInchesPerSecond = meanAbsVelocityDeltaInchesPerSecond;
        this.maxAbsVelocityDeltaInchesPerSecond = maxAbsVelocityDeltaInchesPerSecond;
        this.meanAbsHeadingDeltaDegrees = meanAbsHeadingDeltaDegrees;
        this.maxAbsHeadingDeltaDegrees = maxAbsHeadingDeltaDegrees;
    }

    public long comparisons() {
        return comparisons;
    }

    /** Comparisons where solver and current agreed within tolerance. */
    public long matches() {
        return matches;
    }

    /** Comparisons where the solver found no feasible shot. */
    public long infeasible() {
        return infeasible;
    }

    /** {@code matches / comparisons}, or NaN before any comparison. */
    public double matchRate() {
        return comparisons == 0 ? Double.NaN : (double) matches / comparisons;
    }

    public double meanAbsVelocityDeltaInchesPerSecond() {
        return meanAbsVelocityDeltaInchesPerSecond;
    }

    public double maxAbsVelocityDeltaInchesPerSecond() {
        return maxAbsVelocityDeltaInchesPerSecond;
    }

    public double meanAbsHeadingDeltaDegrees() {
        return meanAbsHeadingDeltaDegrees;
    }

    public double maxAbsHeadingDeltaDegrees() {
        return maxAbsHeadingDeltaDegrees;
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT,
                "ShadowStats[comparisons=%d, matches=%d (%.0f%%), infeasible=%d, "
                        + "velocityDelta mean=%.1f max=%.1f in/s, "
                        + "headingDelta mean=%.2f max=%.2f deg]",
                comparisons, matches, 100.0 * matchRate(), infeasible,
                meanAbsVelocityDeltaInchesPerSecond,
                maxAbsVelocityDeltaInchesPerSecond,
                meanAbsHeadingDeltaDegrees, maxAbsHeadingDeltaDegrees);
    }
}
