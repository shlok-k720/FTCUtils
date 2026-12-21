package com.rmsftc.utils.config.vars;

import java.util.Objects;

/**
 * Who locked the variables for a match, when, and (optionally) why.
 * While a match lock is held, every {@link Var#set(Object)} is blocked
 * with a {@link MatchLockException} so tuning cannot change under a
 * running match. See {@link Variables#lockForMatch(String, String)}.
 */
public final class MatchLock {
    private final String actor;
    private final String reason;
    private final long lockedAtMillis;

    public MatchLock(String actor, String reason, long lockedAtMillis) {
        this.actor = VarChange.normalizeActor(actor);
        this.reason = reason;
        this.lockedAtMillis = lockedAtMillis;
    }

    /** Who engaged the lock. */
    public String getActor() {
        return actor;
    }

    /** Why the lock was engaged, or null when no reason was given. */
    public String getReason() {
        return reason;
    }

    /** When the lock was engaged, wall-clock epoch milliseconds. */
    public long getLockedAtMillis() {
        return lockedAtMillis;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof MatchLock)) {
            return false;
        }
        MatchLock that = (MatchLock) other;
        return lockedAtMillis == that.lockedAtMillis
                && Objects.equals(actor, that.actor)
                && Objects.equals(reason, that.reason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(actor, reason, lockedAtMillis);
    }

    @Override
    public String toString() {
        return "MatchLock(by " + actor + " at " + lockedAtMillis
                + (reason == null ? "" : ", " + reason) + ")";
    }
}
