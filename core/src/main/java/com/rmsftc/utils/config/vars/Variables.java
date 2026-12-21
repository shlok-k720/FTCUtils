package com.rmsftc.utils.config.vars;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import com.rmsftc.utils.logger.Logger;

/**
 * The global registry of variables: every named {@link Var} registers
 * itself here on construction, and {@link Var#at(Object)} registers its
 * {@link Modifier}. Unnamed vars are not registered. Ported from the
 * FTChimera team's vars system. (There is no dashboard registration in
 * this library: the ftc module's {@code DashboardVars} was deleted;
 * consumers that need dashboard upload provide their own.)
 *
 * <p>On top of the registry this class owns three cross-cutting
 * behaviours:
 *
 * <ul>
 *   <li><b>Persistence.</b> Install a {@link VarStorage} with
 *       {@link #setStorage(VarStorage)} — {@link FileVarStorage} on the
 *       robot, {@link InMemoryVarStorage} in ftcsim/tests — then
 *       {@link #save()} / {@link #load()} move a {@link VarSnapshot} of
 *       every named var (values plus provenance history) through it.
 *       {@link #setAutoSave(boolean)} saves after every change.</li>
 *   <li><b>Provenance.</b> Each var records who/when/old/new/source for
 *       every change (see {@link Var#getHistory()}). Attribute a whole
 *       callback at once with
 *       {@link #runWithProvenance(String, VarChangeSource, Runnable)}.</li>
 *   <li><b>Match lock.</b> {@link #lockForMatch(String, String)} blocks
 *       every {@link Var#set(Object)} until
 *       {@link #unlockAfterMatch(String)}, so tuning cannot change
 *       under a running match. Saving stays allowed; loading (which
 *       sets vars) is blocked.</li>
 * </ul>
 *
 * <p>The sets are synchronized and keep registration order: variables
 * are usually created on one thread and read from another (an OpMode, a
 * dashboard callback). If two registered vars share a name, the most
 * recently registered one wins for {@link #find(String)} and
 * persistence; duplicate names are best avoided.
 */
public class Variables {
    public static GarbageCollector garbageCollector = new GarbageCollector();
    public static Set<Var<?>> variables =
            Collections.synchronizedSet(new LinkedHashSet<Var<?>>());
    public static Set<Modifier<?>> modifiers =
            Collections.synchronizedSet(new LinkedHashSet<Modifier<?>>());

    private static volatile VarStorage storage;
    private static volatile boolean autoSave;
    private static volatile MatchLock matchLock;
    private static volatile Supplier<Long> timeMillisSupplier;
    private static volatile int historyLimit = 100;

    private static final Map<Class<?>, VarValueCodec<?>> CODECS_BY_CLASS =
            new ConcurrentHashMap<>();
    private static final Map<String, VarValueCodec<?>> CODECS_BY_ID =
            new ConcurrentHashMap<>();

    private static final ThreadLocal<Integer> SET_DEPTH =
            ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Integer> SUPPRESS_AUTO_SAVE =
            ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Deque<ProvenanceContext>> PROVENANCE =
            ThreadLocal.withInitial(ArrayDeque::new);

    private Variables() {}

    // ------------------------------------------------------------------
    // Registry
    // ------------------------------------------------------------------

    /** Registers a variable (called by every named {@link Var} constructor). */
    public static void add(Var<?> var) {
        variables.add(Objects.requireNonNull(var, "var"));
    }

    /** Registers a modifier (called by {@link Var#at(Object)}). */
    public static void addModifier(Modifier<?> modifier) {
        modifiers.add(Objects.requireNonNull(modifier, "modifier"));
    }

    /** Registered vars in registration order. Unmodifiable copy. */
    public static List<Var<?>> registeredVariables() {
        synchronized (variables) {
            return Collections.unmodifiableList(new ArrayList<>(variables));
        }
    }

    /**
     * The most recently registered var with this name, or null when no
     * registered var has it.
     */
    public static Var<?> find(String name) {
        Var<?> found = null;
        for (Var<?> var : registeredVariables()) {
            if (Objects.equals(name, var.getName())) {
                found = var;
            }
        }
        return found;
    }

    /**
     * Disposes of a variable: nulls and locks it, clears its modifiers,
     * and removes it from the registry. If nulling it is refused (a
     * non-null validator, or the match lock), nothing is removed.
     */
    public static void finalizeVariable(Var<?> var) {
        garbageCollector.collect(var);
        garbageCollector.clearModifiers(modifiers, var);
        variables.remove(var);
        Logger.debug("com.rmsftc.utils: Variables",
                () -> "finalized var " + var.getName());
    }

    // ------------------------------------------------------------------
    // Provenance
    // ------------------------------------------------------------------

    /** Who/source attributed to sets on this thread right now. */
    static final class ProvenanceContext {
        final String actor;
        final VarChangeSource source;

        ProvenanceContext(String actor, VarChangeSource source) {
            this.actor = VarChange.normalizeActor(actor);
            this.source = source == null ? VarChangeSource.UNKNOWN : source;
        }
    }

    static void pushProvenance(String actor, VarChangeSource source) {
        PROVENANCE.get().push(new ProvenanceContext(actor, source));
    }

    static void popProvenance() {
        Deque<ProvenanceContext> stack = PROVENANCE.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    static ProvenanceContext currentProvenance() {
        return PROVENANCE.get().peek();
    }

    /**
     * Runs {@code action} with every {@link Var#set(Object)} inside it
     * attributed to {@code actor} / {@code source} in provenance
     * history — the way to attribute a dashboard callback or a sim
     * harness that sets vars through plain {@code set} calls. An
     * explicit {@link Var#set(Object, String, VarChangeSource)} inside
     * still wins for that set.
     */
    public static void runWithProvenance(String actor, VarChangeSource source,
                                         Runnable action) {
        pushProvenance(actor, source);
        try {
            action.run();
        } finally {
            popProvenance();
        }
    }

    /** Like {@link #runWithProvenance}, returning the action's result. */
    public static <T> T callWithProvenance(String actor, VarChangeSource source,
                                           Supplier<T> action) {
        pushProvenance(actor, source);
        try {
            return action.get();
        } finally {
            popProvenance();
        }
    }

    /** How many provenance entries each var keeps. Default 100. */
    public static int getHistoryLimit() {
        return historyLimit;
    }

    /**
     * Sets the per-var provenance cap, trimming existing histories to
     * fit. Zero keeps no history at all.
     */
    public static void setHistoryLimit(int limit) {
        if (limit < 0) {
            throw new IllegalArgumentException("history limit must be >= 0");
        }
        historyLimit = limit;
        for (Var<?> var : registeredVariables()) {
            var.trimHistory();
        }
    }

    /**
     * The wall-clock millisecond source provenance and the match lock
     * stamp with. Defaults to {@link System#currentTimeMillis()};
     * install a fake in ftcsim/tests for deterministic timestamps.
     * Passing null restores the system clock.
     */
    public static void setTimeMillisSupplier(Supplier<Long> supplier) {
        timeMillisSupplier = supplier;
    }

    /** The installed time source, or the system clock when none is. */
    public static Supplier<Long> getTimeMillisSupplier() {
        Supplier<Long> supplier = timeMillisSupplier;
        return supplier != null ? supplier : System::currentTimeMillis;
    }

    static long nowMillis() {
        Long now = getTimeMillisSupplier().get();
        return now == null ? System.currentTimeMillis() : now;
    }

    // ------------------------------------------------------------------
    // Match lock
    // ------------------------------------------------------------------

    /**
     * Locks every variable for a match: from now on each
     * {@link Var#set(Object)} — named or unnamed, direct or through a
     * {@link Modifier} — throws {@link MatchLockException}, and
     * persistence loads are blocked too. Saving a snapshot stays
     * allowed. Locking while already locked keeps the original lock
     * (and its provenance) and returns it; use
     * {@link #acquireMatchLock(String, String)} when the caller needs
     * to know whether it owns the lock.
     *
     * @return the lock now in effect
     */
    public static MatchLock lockForMatch(String actor, String reason) {
        synchronized (Variables.class) {
            if (matchLock != null) {
                Logger.debug("com.rmsftc.utils: Variables",
                        () -> "match lock already held by " + matchLock.getActor()
                                + "; keeping it");
                return matchLock;
            }
            matchLock = new MatchLock(actor, reason, nowMillis());
            Logger.info("com.rmsftc.utils: Variables",
                    "variables locked for a match by " + matchLock.getActor()
                            + (reason == null ? "" : " (" + reason + ")"));
            return matchLock;
        }
    }

    /** Locks for a match with no reason recorded. */
    public static MatchLock lockForMatch(String actor) {
        return lockForMatch(actor, null);
    }

    /** Locks for a match, attributed to actor {@code "match"}. */
    public static MatchLock lockForMatch() {
        return lockForMatch("match", null);
    }

    /**
     * Locks for a match as a scope: closing the returned scope unlocks
     * only if this call engaged the lock, so nested scopes cannot
     * unlock someone else's match.
     */
    public static MatchLockScope acquireMatchLock(String actor, String reason) {
        synchronized (Variables.class) {
            boolean owner = matchLock == null;
            MatchLock lock = lockForMatch(actor, reason);
            return new MatchLockScope(lock, owner);
        }
    }

    /** Like {@link #acquireMatchLock(String, String)} with no reason. */
    public static MatchLockScope acquireMatchLock(String actor) {
        return acquireMatchLock(actor, null);
    }

    /** Like {@link #acquireMatchLock(String, String)}, actor {@code "match"}. */
    public static MatchLockScope acquireMatchLock() {
        return acquireMatchLock("match", null);
    }

    /**
     * Unlocks the variables after a match. {@code actor} is recorded in
     * the log.
     *
     * @return whether a lock was held (and is now released)
     */
    public static boolean unlockAfterMatch(String actor) {
        synchronized (Variables.class) {
            if (matchLock == null) {
                return false;
            }
            Logger.info("com.rmsftc.utils: Variables",
                    "variables unlocked after match by "
                            + VarChange.normalizeActor(actor)
                            + " (was locked by " + matchLock.getActor() + ")");
            matchLock = null;
            return true;
        }
    }

    /** Unlocks after a match, attributed to actor {@code "match"}. */
    public static boolean unlockAfterMatch() {
        return unlockAfterMatch("match");
    }

    /** Releases {@code lock} only if it is still the lock in effect. */
    static boolean releaseMatchLock(MatchLock lock, String actor) {
        synchronized (Variables.class) {
            if (matchLock != lock) {
                return false;
            }
            return unlockAfterMatch(actor);
        }
    }

    public static boolean isMatchLocked() {
        return matchLock != null;
    }

    /** The lock in effect, or null when the variables are unlocked. */
    public static MatchLock getMatchLock() {
        return matchLock;
    }

    // ------------------------------------------------------------------
    // Persistence
    // ------------------------------------------------------------------

    /**
     * Installs the storage {@link #save()} / {@link #load()} (and
     * auto-save) use: {@link FileVarStorage} on the robot,
     * {@link InMemoryVarStorage} in ftcsim/tests. This one line is the
     * whole swap. Passing null uninstalls.
     */
    public static void setStorage(VarStorage newStorage) {
        storage = newStorage;
        Logger.debug("com.rmsftc.utils: Variables",
                () -> "variable storage: "
                        + (newStorage == null ? "none" : newStorage.describe()));
    }

    /** The installed storage, or null when none is. */
    public static VarStorage getStorage() {
        return storage;
    }

    /**
     * When true (and a storage is installed), every change to a named
     * var saves a fresh snapshot, so dashboard tuning survives a
     * restart without anyone remembering to save. A failed auto-save is
     * logged, never thrown into the set that triggered it. Default
     * false.
     */
    public static void setAutoSave(boolean enabled) {
        autoSave = enabled;
    }

    public static boolean isAutoSave() {
        return autoSave;
    }

    /**
     * Registers a codec so vars of a custom type persist. Built-in
     * types (Double, Float, Integer, Long, Boolean, String, enums)
     * need no codec and their type tags cannot be reused.
     */
    public static void registerValueCodec(VarValueCodec<?> codec) {
        Objects.requireNonNull(codec, "codec");
        String typeId = Objects.requireNonNull(codec.typeId(), "codec typeId");
        Class<?> type = Objects.requireNonNull(codec.type(), "codec type");
        if (VarValueCodecs.isBuiltInTypeId(typeId)) {
            throw new IllegalArgumentException("Codec typeId '" + typeId
                    + "' is a built-in tag and cannot be reused");
        }
        VarValueCodec<?> previous = CODECS_BY_CLASS.put(type, codec);
        if (previous != null && !previous.typeId().equals(typeId)) {
            CODECS_BY_ID.remove(previous.typeId(), previous);
        }
        CODECS_BY_ID.put(typeId, codec);
    }

    /** Removes the codec registered for {@code type}, if any. */
    public static boolean unregisterValueCodec(Class<?> type) {
        VarValueCodec<?> removed = CODECS_BY_CLASS.remove(type);
        if (removed == null) {
            return false;
        }
        CODECS_BY_ID.remove(removed.typeId(), removed);
        return true;
    }

    static Map<Class<?>, VarValueCodec<?>> codecsByClass() {
        return Collections.unmodifiableMap(CODECS_BY_CLASS);
    }

    /**
     * A snapshot of every named var — newest registration per name —
     * with encoded values and provenance history. Immutable vars,
     * vars whose type has no codec, and null-valued vars whose type
     * cannot be inferred from history are skipped and logged, never
     * half-written.
     * Allowed while match-locked: it only reads.
     */
    public static VarSnapshot snapshot() {
        Map<String, Var<?>> newestByName = new LinkedHashMap<>();
        for (Var<?> var : registeredVariables()) {
            if (var.getName() != null) {
                newestByName.put(var.getName(), var);
            }
        }
        List<StoredVar> stored = new ArrayList<>();
        for (Var<?> var : newestByName.values()) {
            StoredVar encoded = encodeVar(var);
            if (encoded != null) {
                stored.add(encoded);
            }
        }
        return new VarSnapshot(stored);
    }

    private static StoredVar encodeVar(Var<?> var) {
        if (!var.isMutable()) {
            Logger.debug("com.rmsftc.utils: Variables",
                    () -> "not persisting immutable var '" + var.getName() + "'");
            return null;
        }
        Object value = var.get();
        String type;
        String encodedValue;
        if (value != null) {
            VarValueCodecs.Encoded encoded =
                    VarValueCodecs.encode(value, CODECS_BY_CLASS);
            if (encoded == null) {
                Logger.warn("com.rmsftc.utils: Variables",
                        "not persisting var '" + var.getName() + "': no codec for "
                                + value.getClass().getName()
                                + " (register one with Variables.registerValueCodec)");
                return null;
            }
            type = encoded.getType();
            encodedValue = encoded.getValue();
        } else {
            type = inferType(var);
            if (type == null) {
                Logger.warn("com.rmsftc.utils: Variables",
                        "not persisting var '" + var.getName()
                                + "': value is null and its type is unknown");
                return null;
            }
            encodedValue = null;
        }
        List<StoredVarChange> history = new ArrayList<>();
        for (VarChange<?> change : var.getHistory()) {
            String oldEncoded = VarValueCodecs.encodeAs(
                    type, change.getOldValue(), CODECS_BY_ID);
            String newEncoded = VarValueCodecs.encodeAs(
                    type, change.getNewValue(), CODECS_BY_ID);
            if ((change.getOldValue() != null && oldEncoded == null)
                    || (change.getNewValue() != null && newEncoded == null)) {
                Logger.debug("com.rmsftc.utils: Variables",
                        () -> "dropping a provenance entry for '" + var.getName()
                                + "' that does not encode as " + type);
                continue;
            }
            history.add(new StoredVarChange(change.getActor(),
                    change.getTimestampMillis(), change.getSource(),
                    oldEncoded, newEncoded));
        }
        return new StoredVar(var.getName(), type, encodedValue, history);
    }

    /** The type of a null-valued var, from its newest history value. */
    private static String inferType(Var<?> var) {
        List<? extends VarChange<?>> history = var.getHistory();
        for (int i = history.size() - 1; i >= 0; i--) {
            VarChange<?> change = history.get(i);
            Object candidate = change.getNewValue() != null
                    ? change.getNewValue() : change.getOldValue();
            if (candidate != null) {
                VarValueCodecs.Encoded encoded =
                        VarValueCodecs.encode(candidate, CODECS_BY_CLASS);
                if (encoded != null) {
                    return encoded.getType();
                }
            }
        }
        return null;
    }

    /**
     * Applies a snapshot to the registered vars. Stored names with no
     * registered var are skipped (stale config, not an error); numeric
     * values coerce across numeric types. Each applied var's provenance
     * history is replaced by the stored history, plus a
     * {@link VarChangeSource#PERSISTENCE} entry by {@code actor} when
     * the value actually changes.
     *
     * <p>All-or-nothing: every stored value is decoded and validated
     * before any var is touched, so a bad snapshot changes nothing.
     * Immutable vars are the one exception: they are skipped and
     * reported in the result, since a final var is not tunable config.
     *
     * @throws MatchLockException if locked for a match (and the
     *         snapshot is non-empty)
     * @throws VarStorageException if any value does not decode or
     *         fails its var's validators
     */
    public static VarLoadResult restore(VarSnapshot snapshot, String actor) {
        Objects.requireNonNull(snapshot, "snapshot");
        MatchLock lock = matchLock;
        if (lock != null && !snapshot.isEmpty()) {
            throw new MatchLockException(lock, null);
        }
        List<RestorePlan> plans = new ArrayList<>();
        List<String> skippedUnknown = new ArrayList<>();
        List<String> skippedImmutable = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (StoredVar stored : snapshot.storedVars()) {
            Var<?> var = find(stored.getName());
            if (var == null) {
                skippedUnknown.add(stored.getName());
                continue;
            }
            if (!var.isMutable()) {
                skippedImmutable.add(stored.getName());
                continue;
            }
            try {
                plans.add(planRestore(var, stored));
            } catch (RuntimeException e) {
                errors.add("'" + stored.getName() + "': " + e.getMessage());
            }
        }
        if (!errors.isEmpty()) {
            StringBuilder message = new StringBuilder(
                    "Cannot restore snapshot, no vars changed:");
            for (String error : errors) {
                message.append(' ').append(error).append(';');
            }
            throw new VarStorageException(message.toString());
        }
        List<String> applied = new ArrayList<>();
        List<String> unchanged = new ArrayList<>();
        beginSuppressAutoSave();
        try {
            for (RestorePlan plan : plans) {
                boolean changed = plan.apply(actor);
                (changed ? applied : unchanged).add(plan.var.getName());
            }
        } finally {
            endSuppressAutoSave();
        }
        VarLoadResult result = new VarLoadResult(
                applied, unchanged, skippedUnknown, skippedImmutable);
        Logger.debug("com.rmsftc.utils: Variables", () -> "restored " + result);
        return result;
    }

    /** Like {@link #restore(VarSnapshot, String)}, actor {@code "persistence"}. */
    public static VarLoadResult restore(VarSnapshot snapshot) {
        return restore(snapshot, "persistence");
    }

    private static RestorePlan planRestore(Var<?> var, StoredVar stored) {
        Object current = var.get();
        Class<?> targetType = current == null ? null : current.getClass();
        Object decoded = VarValueCodecs.decode(stored.getType(),
                stored.getEncodedValue(), targetType, CODECS_BY_ID);
        @SuppressWarnings("unchecked")
        Var<Object> uncheckedVar = (Var<Object>) var;
        uncheckedVar.validateValue(decoded);
        List<VarChange<Object>> history = new ArrayList<>();
        for (StoredVarChange change : stored.getHistory()) {
            Object oldValue = VarValueCodecs.decode(stored.getType(),
                    change.getEncodedOldValue(), targetType, CODECS_BY_ID);
            Object newValue = VarValueCodecs.decode(stored.getType(),
                    change.getEncodedNewValue(), targetType, CODECS_BY_ID);
            history.add(new VarChange<>(stored.getName(), oldValue, newValue,
                    change.getActor(), change.getTimestampMillis(),
                    change.getSource()));
        }
        return new RestorePlan(uncheckedVar, decoded, history);
    }

    private static final class RestorePlan {
        final Var<Object> var;
        final Object value;
        final List<VarChange<Object>> history;

        RestorePlan(Var<Object> var, Object value, List<VarChange<Object>> history) {
            this.var = var;
            this.value = value;
            this.history = history;
        }

        boolean apply(String actor) {
            return var.restoreValue(value, actor, history);
        }
    }

    /**
     * Snapshots the named vars into {@code storage}.
     *
     * @return the snapshot that was saved
     */
    public static VarSnapshot saveTo(VarStorage storage) throws IOException {
        Objects.requireNonNull(storage, "storage");
        VarSnapshot snapshot = snapshot();
        storage.save(snapshot);
        Logger.debug("com.rmsftc.utils: Variables",
                () -> "saved " + snapshot.size() + " vars to " + storage.describe());
        return snapshot;
    }

    /**
     * Loads a snapshot from {@code storage} and restores it. Nothing
     * stored yet is an empty result, not an error.
     */
    public static VarLoadResult loadFrom(VarStorage storage, String actor)
            throws IOException {
        Objects.requireNonNull(storage, "storage");
        VarSnapshot snapshot = storage.load();
        if (snapshot == null) {
            Logger.debug("com.rmsftc.utils: Variables",
                    () -> "nothing stored in " + storage.describe() + " yet");
            return VarLoadResult.none();
        }
        return restore(snapshot, actor);
    }

    /** Like {@link #loadFrom(VarStorage, String)}, actor {@code "persistence"}. */
    public static VarLoadResult loadFrom(VarStorage storage) throws IOException {
        return loadFrom(storage, "persistence");
    }

    /** Saves through the installed storage. See {@link #setStorage}. */
    public static VarSnapshot save() throws IOException {
        return saveTo(requireStorage());
    }

    /** Loads through the installed storage. See {@link #setStorage}. */
    public static VarLoadResult load(String actor) throws IOException {
        return loadFrom(requireStorage(), actor);
    }

    /** Like {@link #load(String)}, actor {@code "persistence"}. */
    public static VarLoadResult load() throws IOException {
        return load("persistence");
    }

    private static VarStorage requireStorage() {
        VarStorage installed = storage;
        if (installed == null) {
            throw new IllegalStateException("No VarStorage installed; "
                    + "call Variables.setStorage(...) first");
        }
        return installed;
    }

    // ------------------------------------------------------------------
    // Set bookkeeping (called by Var)
    // ------------------------------------------------------------------

    /** @return whether this is the outermost set on this thread */
    static boolean beginSet() {
        int depth = SET_DEPTH.get();
        SET_DEPTH.set(depth + 1);
        return depth == 0;
    }

    static void endSet() {
        SET_DEPTH.set(Math.max(0, SET_DEPTH.get() - 1));
    }

    static void beginSuppressAutoSave() {
        SUPPRESS_AUTO_SAVE.set(SUPPRESS_AUTO_SAVE.get() + 1);
    }

    static void endSuppressAutoSave() {
        SUPPRESS_AUTO_SAVE.set(Math.max(0, SUPPRESS_AUTO_SAVE.get() - 1));
    }

    /**
     * A named var changed (outermost set on this thread): auto-save if
     * enabled. Failures are logged, never thrown into the set.
     */
    static void onVarChanged(Var<?> var) {
        VarStorage installed = storage;
        if (!autoSave || installed == null || var.getName() == null
                || SUPPRESS_AUTO_SAVE.get() > 0) {
            return;
        }
        try {
            saveTo(installed);
        } catch (IOException | RuntimeException e) {
            Logger.warn("com.rmsftc.utils: Variables",
                    "auto-save to " + installed.describe() + " failed", e);
        }
    }
}
