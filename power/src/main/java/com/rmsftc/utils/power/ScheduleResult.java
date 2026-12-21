package com.rmsftc.utils.power;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** What one {@link HardwareScheduler#runDue()} call did. Immutable. */
public final class ScheduleResult {
    private final long loopIndex;
    private final List<String> ran;
    private final List<String> deferred;
    private final List<String> failed;
    private final double durationMillis;

    ScheduleResult(long loopIndex, List<String> ran,
                   List<String> deferred, List<String> failed,
                   double durationMillis) {
        this.loopIndex = loopIndex;
        this.ran = Collections.unmodifiableList(new ArrayList<>(ran));
        this.deferred = Collections.unmodifiableList(
                new ArrayList<>(deferred));
        this.failed = Collections.unmodifiableList(new ArrayList<>(failed));
        this.durationMillis = durationMillis;
    }

    static ScheduleResult empty(long loopIndex) {
        return new ScheduleResult(loopIndex,
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Collections.<String>emptyList(), 0);
    }

    /** Scheduler loop counter for this call (starts at 0). */
    public long getLoopIndex() { return loopIndex; }
    /** Tasks that ran, in run order. */
    public List<String> getRan() { return ran; }
    /** Due tasks pushed to a later loop by the per-loop caps. */
    public List<String> getDeferred() { return deferred; }
    /** Tasks whose body threw (subset of {@link #getRan()}). */
    public List<String> getFailed() { return failed; }
    /** Wall time spent inside {@code runDue()} (task bodies included). */
    public double getDurationMillis() { return durationMillis; }

    public String summary() {
        return String.format(Locale.ROOT,
                "Scheduler loop %d ran %s deferred %s%s in %.2fms",
                loopIndex, ran, deferred,
                failed.isEmpty() ? "" : " failed " + failed,
                durationMillis);
    }

    @Override public String toString() { return summary(); }
}
