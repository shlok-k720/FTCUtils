package com.rmsftc.utils.config.vars;

import com.rmsftc.utils.logger.Logger;

/**
 * A temporary override of a {@link Var}: {@link #apply()} sets the var to
 * the override value, {@link #revert()} restores the value the var had
 * when this modifier was created. Ported from the FTChimera team's vars
 * system (without dashboard upload, which is not part of this library:
 * the ftc module's {@code DashboardVars} was deleted; consumers that need
 * dashboard upload provide their own).
 *
 * <p>Both operations go through
 * {@link Var#set(Object, String, VarChangeSource)} attributed to
 * {@link VarChangeSource#MODIFIER}, so a match-locked or immutable var
 * or a value that fails validation still throws, and the provenance
 * history shows the override coming and going.
 */
public class Modifier<T> {
    volatile Var<T> var;
    T value;
    T original;
    private boolean applied;

    public Modifier(Var<T> variable, T value) {
        this.var = variable;
        this.value = value;
        this.original = var.get();
    }

    /** Sets the var to the override value. */
    public void apply() {
        apply("modifier");
    }

    /** Sets the var to the override value, attributed to {@code actor}. */
    public void apply(String actor) {
        this.var.set(value, actor, VarChangeSource.MODIFIER);
        applied = true;
        Logger.debug("com.rmsftc.utils: Modifier",
                () -> "applied override " + value + " to var " + var.getName()
                        + " (was " + original + ")");
    }

    /** Restores the value the var had when this modifier was created. */
    public void revert() {
        revert("modifier");
    }

    /** Restores the original value, attributed to {@code actor}. */
    public void revert(String actor) {
        this.var.set(original, actor, VarChangeSource.MODIFIER);
        applied = false;
        Logger.debug("com.rmsftc.utils: Modifier",
                () -> "reverted var " + var.getName() + " to " + original);
    }

    /** The value the var had when this modifier was created. */
    public T getOriginal() {
        return original;
    }

    /** The override value this modifier applies. */
    public T getValue() {
        return value;
    }

    public boolean applied() {
        return applied;
    }

    public Var<T> getVar() {
        return var;
    }
}
