package com.rmsftc.utils.config.vars;

/**
 * A {@link Var#set(Object)} (or a persistence restore, which sets vars)
 * was attempted while the variables are locked for a match. Extends
 * {@link IllegalStateException}, the same type an immutable var throws,
 * so existing catch blocks keep working.
 */
public class MatchLockException extends IllegalStateException {
    private final MatchLock matchLock;
    private final String varName;

    public MatchLockException(MatchLock matchLock, String varName) {
        super("Cannot set var " + (varName == null ? "(unnamed)" : "'" + varName + "'")
                + ": variables are locked for a match by "
                + (matchLock == null ? "unknown" : matchLock.getActor())
                + (matchLock == null || matchLock.getReason() == null
                        ? "" : " (" + matchLock.getReason() + ")"));
        this.matchLock = matchLock;
        this.varName = varName;
    }

    /** The lock that blocked the set. */
    public MatchLock getMatchLock() {
        return matchLock;
    }

    /** The var that was being set, or null when unnamed. */
    public String getVarName() {
        return varName;
    }
}
