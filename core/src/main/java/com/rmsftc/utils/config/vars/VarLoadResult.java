package com.rmsftc.utils.config.vars;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What a snapshot restore did, by var name: which vars took a new
 * value, which already held the stored value, which stored names
 * matched no registered var (stale config from older code), and which
 * matched an immutable var. The last two are skipped, not errors.
 */
public final class VarLoadResult {
    private final List<String> appliedNames;
    private final List<String> unchangedNames;
    private final List<String> skippedUnknownNames;
    private final List<String> skippedImmutableNames;

    VarLoadResult(List<String> appliedNames, List<String> unchangedNames,
                  List<String> skippedUnknownNames,
                  List<String> skippedImmutableNames) {
        this.appliedNames = copy(appliedNames);
        this.unchangedNames = copy(unchangedNames);
        this.skippedUnknownNames = copy(skippedUnknownNames);
        this.skippedImmutableNames = copy(skippedImmutableNames);
    }

    static VarLoadResult none() {
        return new VarLoadResult(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Collections.<String>emptyList());
    }

    private static List<String> copy(List<String> names) {
        return names == null
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(names));
    }

    /** Vars whose value changed to the stored value. */
    public List<String> getAppliedNames() {
        return appliedNames;
    }

    /** Vars that already held the stored value (history still restored). */
    public List<String> getUnchangedNames() {
        return unchangedNames;
    }

    /** Stored names with no registered var; skipped. */
    public List<String> getSkippedUnknownNames() {
        return skippedUnknownNames;
    }

    /** Stored names whose var is immutable ({@link Var#makeFinal()}); skipped. */
    public List<String> getSkippedImmutableNames() {
        return skippedImmutableNames;
    }

    /** True when nothing was stored or nothing matched a registered var. */
    public boolean isEmpty() {
        return appliedNames.isEmpty() && unchangedNames.isEmpty();
    }

    @Override
    public String toString() {
        return "VarLoadResult(applied=" + appliedNames
                + ", unchanged=" + unchangedNames
                + ", skippedUnknown=" + skippedUnknownNames
                + ", skippedImmutable=" + skippedImmutableNames + ")";
    }
}
