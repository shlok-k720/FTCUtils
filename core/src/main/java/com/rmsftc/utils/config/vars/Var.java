package com.rmsftc.utils.config.vars;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import com.rmsftc.utils.logger.Logger;

/**
 * A read/write variable: a value that can be read with {@link #get()} and
 * changed with {@link #set(Object)}. It is a {@link VarProvider}, so it can
 * be used anywhere a {@link ValGetter} or a {@link ValSetter} is expected.
 *
 * <p>A {@code Var} either owns its value ({@link #Var(Object)}) or delegates
 * to another provider ({@link #Var(VarProvider)}), for example a field on a
 * mechanism or a dashboard-tunable value. Use {@link Val} for a value that
 * should only be read.
 *
 * <p>Named variables (built with {@link #Var(String, Object, Validator[])})
 * carry a {@link Section} (dashboard category + name) and register
 * themselves in {@link Variables}. {@link #set(Object)} enforces the match
 * lock first (see {@link Variables#lockForMatch(String, String)}), then the
 * mutability lock, then the {@link Validator}s. Unnamed variables have no
 * section, no validators, and are not registered — but the match lock
 * still blocks their sets.
 *
 * <p>Every set that actually changes the value records provenance — who,
 * when, old value, new value, and {@link VarChangeSource} — in
 * {@link #getHistory()}. Plain {@link #set(Object)} is attributed to actor
 * {@code "unknown"} via {@link VarChangeSource#CODE}; use
 * {@link #set(Object, String, VarChangeSource)} to attribute a change
 * properly (dashboard tuning, simulation, ...). Named vars also persist
 * through {@link Variables} storage, history included.
 *
 * <pre>
 * Var&lt;Double&gt; kP = new Var&lt;&gt;(0.1);
 * kP.set(0.15);
 * double gain = kP.get();
 *
 * Var&lt;Double&gt; maxSpeed = new Var&lt;&gt;("Max speed", 0.8, Validator.inRange(0.0, 1.0));
 * maxSpeed.set(0.6, "shlok", VarChangeSource.DASHBOARD);
 * Modifier&lt;Double&gt; slow = maxSpeed.at(0.4); // temporary override, revertible
 * </pre>
 *
 * @param <T> the value type
 */
public class Var<T> implements VarProvider<T> {
    private volatile T value;
    private final VarProvider<T> provider;
    private final Validation<T> validation;
    private volatile boolean mutable;
    private final List<VarChange<T>> history =
            Collections.synchronizedList(new ArrayList<VarChange<T>>());

    /** The dashboard section (category + name), or null when unnamed. */
    public final Section section;

    /** A variable holding {@code value} (null if not given). */
    public Var() {
        this((T) null);
    }

    /** A variable holding {@code value}. */
    public Var(T value) {
        this(null, value, null, Collections.<Validator<T>>emptyList());
    }

    /**
     * A variable delegating to {@code provider}: {@link #get()} and
     * {@link #set(Object)} read and write through it, so this variable is
     * another name for the same underlying value.
     */
    public Var(VarProvider<T> provider) {
        this(null, null, provider, Collections.<Validator<T>>emptyList());
    }

    /**
     * A named, field-backed variable. The name becomes the dashboard
     * section name (category {@link Section#VARIABLES_CATEGORY}), and the
     * variable registers itself in {@link Variables}. The initial value is
     * not validated and records no provenance; {@link #set(Object)}
     * validates every later value against {@code validators}.
     */
    @SafeVarargs
    public Var(String name, T value, Validator<T>... validators) {
        this(name, value, null, Arrays.asList(validators));
    }

    /**
     * A named, provider-backed variable: like
     * {@link #Var(String, Object, Validator[])} but reads and writes
     * through {@code provider}.
     */
    @SafeVarargs
    public Var(String name, VarProvider<T> provider, Validator<T>... validators) {
        this(name, null, provider, Arrays.asList(validators));
    }

    private Var(String name, T value, VarProvider<T> provider,
                Collection<Validator<T>> validators) {
        this.section = name == null ? null : new Section(Section.VARIABLES_CATEGORY, name, false);
        this.validation = new Validation<>(validators);
        this.value = value;
        this.provider = provider;
        this.mutable = true;
        if (name != null) {
            Variables.add(this);
        }
    }

    private String describe() {
        return getName() == null ? "(unnamed)" : "'" + getName() + "'";
    }

    /** The name, or null when unnamed. */
    public String getName() {
        return section == null ? null : section.name;
    }

    @Override
    public T get() {
        return provider != null ? provider.get() : value;
    }

    /**
     * Sets the value, attributed to actor {@code "unknown"} via
     * {@link VarChangeSource#CODE} in the provenance history.
     *
     * @throws MatchLockException if the variables are locked for a match
     * @throws IllegalStateException if this var is immutable
     * @throws IllegalArgumentException if a validator rejects the value
     */
    @Override
    public void set(T value) {
        // Inside a provenance scope (a dashboard callback, a restore, a
        // provider delegation) the scope's actor/source apply; a bare
        // set is unknown code.
        Variables.ProvenanceContext context = Variables.currentProvenance();
        if (context != null) {
            set(value, context.actor, context.source);
        } else {
            set(value, "unknown", VarChangeSource.CODE);
        }
    }

    /**
     * Sets the value with provenance: {@code actor} is who is making the
     * change (a person, subsystem, or tool; blank becomes
     * {@code "unknown"}) and {@code source} is where it came from (null
     * becomes {@link VarChangeSource#UNKNOWN}). A set to the value the
     * var already holds applies but records no history entry.
     *
     * @throws MatchLockException if the variables are locked for a match
     * @throws IllegalStateException if this var is immutable
     * @throws IllegalArgumentException if a validator rejects the value
     */
    public void set(T value, String actor, VarChangeSource source) {
        boolean outermost = Variables.beginSet();
        Variables.pushProvenance(actor, source);
        try {
            synchronized (this) {
                checkSetAllowed(value);
                T oldValue = get();
                applyValue(value);
                T newValue = get();
                if (!Objects.equals(oldValue, newValue)) {
                    record(new VarChange<>(getName(), oldValue, newValue,
                            actor, Variables.nowMillis(), source));
                    if (outermost) {
                        Variables.onVarChanged(this);
                    }
                }
            }
        } finally {
            Variables.popProvenance();
            Variables.endSet();
        }
    }

    /** Match lock, mutability, and validators, in that order. */
    private void checkSetAllowed(T value) {
        MatchLock lock = Variables.getMatchLock();
        if (lock != null) {
            // Dashboard/tuning writes often swallow this throw; the log
            // line is how the rejected write stays visible.
            Logger.warn("com.rmsftc.utils: Var",
                    "rejected set on var " + describe() + " to " + value
                            + ": locked for a match by " + lock.getActor());
            throw new MatchLockException(lock, getName());
        }
        if (!mutable) {
            Logger.warn("com.rmsftc.utils: Var",
                    "rejected set on immutable var " + describe() + " to " + value);
            throw new IllegalStateException("Cannot modify an immutable Var");
        }
        validateValue(value);
    }

    /** Runs this var's validators, logging and rethrowing a rejection. */
    void validateValue(T value) {
        try {
            validation.validate(value);
        } catch (IllegalArgumentException e) {
            Logger.warn("com.rmsftc.utils: Var",
                    "rejected set on var " + describe() + " to " + value, e);
            throw e;
        }
    }

    private void applyValue(T value) {
        if (provider != null) {
            provider.set(value);
        } else {
            this.value = value;
        }
    }

    private void record(VarChange<T> change) {
        history.add(change);
        trimHistory();
    }

    /** Drops the oldest entries beyond {@link Variables#getHistoryLimit()}. */
    void trimHistory() {
        int limit = Variables.getHistoryLimit();
        synchronized (history) {
            while (history.size() > limit) {
                history.remove(0);
            }
        }
    }

    /**
     * Provenance for this var, oldest first: every set that changed the
     * value, with who/when/old/new/source. Capped at
     * {@link Variables#getHistoryLimit()} entries. The returned list is
     * an unmodifiable copy.
     */
    public List<VarChange<T>> getHistory() {
        synchronized (history) {
            return Collections.unmodifiableList(new ArrayList<>(history));
        }
    }

    /** The most recent recorded change, or null when there is none. */
    public VarChange<T> getLastChange() {
        synchronized (history) {
            return history.isEmpty() ? null : history.get(history.size() - 1);
        }
    }

    /** Forgets this var's provenance history. The value is unchanged. */
    public void clearHistory() {
        history.clear();
    }

    /**
     * Applies a persisted value and replaces the provenance history with
     * the stored one, appending a {@link VarChangeSource#PERSISTENCE}
     * entry when the value actually changes. Called by
     * {@link Variables#restore(VarSnapshot, String)} after it has
     * pre-checked every var, so a restore applies all or nothing.
     *
     * @return whether the value changed
     */
    boolean restoreValue(T value, String actor, List<VarChange<T>> storedHistory) {
        // A provider-backed var delegates to another var's set; the
        // provenance scope attributes that nested set to this restore,
        // and auto-save stays off until the whole restore is done.
        Variables.pushProvenance(actor, VarChangeSource.PERSISTENCE);
        Variables.beginSuppressAutoSave();
        try {
            return restoreValueLocked(value, actor, storedHistory);
        } finally {
            Variables.endSuppressAutoSave();
            Variables.popProvenance();
        }
    }

    private boolean restoreValueLocked(T value, String actor,
                                       List<VarChange<T>> storedHistory) {
        synchronized (this) {
            checkSetAllowed(value);
            T oldValue = get();
            applyValue(value);
            T newValue = get();
            synchronized (history) {
                history.clear();
                history.addAll(storedHistory);
            }
            boolean changed = !Objects.equals(oldValue, newValue);
            if (changed) {
                record(new VarChange<>(getName(), oldValue, newValue, actor,
                        Variables.nowMillis(), VarChangeSource.PERSISTENCE));
            } else {
                trimHistory();
            }
            return changed;
        }
    }

    /** Locks the variable: {@link #set(Object)} throws until {@link #makeMutable()}. */
    public void makeFinal() {
        this.mutable = false;
    }

    /** Unlocks the variable. */
    public void makeMutable() {
        this.mutable = true;
    }

    public boolean isMutable() {
        return mutable;
    }

    /**
     * A temporary override of this variable: {@link Modifier#apply()} sets
     * it to {@code value}, {@link Modifier#revert()} restores the value it
     * had when this was called. The modifier is registered in
     * {@link Variables}, and its sets are attributed to
     * {@link VarChangeSource#MODIFIER} in the provenance history.
     */
    public Modifier<T> at(T value) {
        Modifier<T> modifier = new Modifier<>(this, value);
        Variables.addModifier(modifier);
        return modifier;
    }

    @Override
    public String toString() {
        return "Var(" + get() + ")";
    }
}
