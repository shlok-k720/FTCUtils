package com.rmsftc.utils.config.vars;

/**
 * A match lock held for a scope: {@link #close()} unlocks, but only if
 * this scope is the one that engaged the lock. If the variables were
 * already locked when the scope was acquired, closing it changes
 * nothing, so nested scopes cannot unlock someone else's match.
 *
 * <pre>
 * try (MatchLockScope lock = Variables.acquireMatchLock("opmode", "match")) {
 *     runMatch(); // every Var.set inside is blocked
 * }
 * </pre>
 */
public final class MatchLockScope implements AutoCloseable {
    private final MatchLock lock;
    private final boolean owner;
    private boolean closed;

    MatchLockScope(MatchLock lock, boolean owner) {
        this.lock = lock;
        this.owner = owner;
    }

    /** The lock in effect for this scope. */
    public MatchLock getLock() {
        return lock;
    }

    /** Whether this scope engaged the lock (and so will release it). */
    public boolean isOwner() {
        return owner;
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (owner) {
            Variables.releaseMatchLock(lock, lock.getActor());
        }
    }
}
