package com.rmsftc.utils.ftc.daemons;

/**
 * Immutable facts about one daemon tick, handed to
 * {@link Daemon#tick(DaemonContext)}.
 */
public final class DaemonContext {
    private final long tickIndex;
    private final long sessionId;
    private final double dtSeconds;
    private final long scheduledNanos;

    public DaemonContext(long tickIndex, long sessionId, double dtSeconds, long scheduledNanos) {
        this.tickIndex = tickIndex;
        this.sessionId = sessionId;
        this.dtSeconds = dtSeconds;
        this.scheduledNanos = scheduledNanos;
    }

    /** Tick number within the session, starting at 0. */
    public long getTickIndex() {
        return tickIndex;
    }

    /**
     * Which start/stop session this tick belongs to. Increments on every
     * {@link Daemons#start()}; a daemon can use a change here to reset
     * per-session state (the first tick of a session reports dt 0).
     */
    public long getSessionId() {
        return sessionId;
    }

    /**
     * Seconds since the previous tick was scheduled (0 on a session's first
     * tick). This is the <em>daemon</em> tick interval — with the default
     * period, about 0.005 — not the OpMode loop dt.
     */
    public double getDtSeconds() {
        return dtSeconds;
    }

    /** {@link System#nanoTime()} timestamp this tick was scheduled for. */
    public long getScheduledNanos() {
        return scheduledNanos;
    }
}
