package com.rmsftc.utils.health;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The immutable result of one {@link Preflight#runAll()}: every
 * check's {@link CheckResult} in registration order, the overall
 * status, and the one question that matters before a match —
 * {@link #isReady()}.
 *
 * <p>Ready means: at least one check actually ran, no required check
 * failed, and the overall status is not {@code UNKNOWN}. Warnings
 * (including optional-check failures, which degrade to warnings)
 * still count as ready — they are the "look at this in the pit" list,
 * shown by {@link #problems()}.
 */
public final class PreflightReport {
    private final List<CheckResult> results;
    private final long timestampNanos;
    private final long durationNanos;
    private final HealthStatus overallStatus;

    PreflightReport(List<CheckResult> results, long timestampNanos, long durationNanos) {
        this.results = Collections.unmodifiableList(new ArrayList<>(results));
        this.timestampNanos = timestampNanos;
        this.durationNanos = Math.max(0, durationNanos);
        this.overallStatus = computeOverall(this.results);
    }

    private static HealthStatus computeOverall(List<CheckResult> results) {
        HealthStatus worst = null;
        for (CheckResult result : results) {
            HealthStatus effective = result.effectiveStatus();
            if (effective == HealthStatus.SKIPPED) {
                continue;
            }
            worst = worst == null ? effective : HealthStatus.worst(worst, effective);
        }
        // Nothing ran (or everything was skipped): nothing verified.
        return worst == null ? HealthStatus.UNKNOWN : worst;
    }

    /** Every result, in the order the checks were registered. */
    public List<CheckResult> getResults() {
        return results;
    }

    /** Clock nanos when the run finished. */
    public long getTimestampNanos() {
        return timestampNanos;
    }

    /** Wall time of the whole run (sum of the checks, roughly). */
    public long getDurationNanos() {
        return durationNanos;
    }

    public double getDurationMillis() {
        return durationNanos / 1_000_000.0;
    }

    /** Worst effective status; optional failures count as warnings. */
    public HealthStatus getOverallStatus() {
        return overallStatus;
    }

    /** Safe to run a match: see the class docs for the exact rule. */
    public boolean isReady() {
        if (results.isEmpty() || overallStatus == HealthStatus.UNKNOWN) {
            return false;
        }
        for (CheckResult result : results) {
            if (result.isRequired() && result.getStatus() == HealthStatus.FAIL) {
                return false;
            }
        }
        return true;
    }

    public int count(HealthStatus status) {
        int count = 0;
        for (CheckResult result : results) {
            if (result.getStatus() == status) {
                count++;
            }
        }
        return count;
    }

    public int getPassCount() {
        return count(HealthStatus.PASS);
    }

    public int getWarnCount() {
        return count(HealthStatus.WARN);
    }

    public int getFailCount() {
        return count(HealthStatus.FAIL);
    }

    public int getSkippedCount() {
        return count(HealthStatus.SKIPPED);
    }

    /** Results with the given status, in registration order. */
    public List<CheckResult> withStatus(HealthStatus status) {
        List<CheckResult> matching = new ArrayList<>();
        for (CheckResult result : results) {
            if (result.getStatus() == status) {
                matching.add(result);
            }
        }
        return matching;
    }

    /** Everything a human should look at: warnings and failures. */
    public List<CheckResult> problems() {
        List<CheckResult> problems = new ArrayList<>();
        for (CheckResult result : results) {
            if (result.isProblem()) {
                problems.add(result);
            }
        }
        return problems;
    }

    /** The result for one check name, or null when not in this report. */
    public CheckResult result(String name) {
        for (CheckResult result : results) {
            if (result.getName().equals(name)) {
                return result;
            }
        }
        return null;
    }

    /**
     * One telemetry-ready line:
     * {@code "Preflight: READY (5 passed, 1 warning, 0 failed, 1 skipped)"}
     * or {@code "Preflight: NOT READY — battery, camera (…)"} naming
     * the required failures.
     */
    public String summary() {
        StringBuilder out = new StringBuilder("Preflight: ");
        if (results.isEmpty()) {
            return out.append("no checks registered").toString();
        }
        if (isReady()) {
            out.append("READY");
        } else {
            out.append("NOT READY");
            List<String> blockers = new ArrayList<>();
            for (CheckResult result : results) {
                if (result.isRequired() && result.getStatus() == HealthStatus.FAIL) {
                    blockers.add(result.getName());
                }
            }
            if (!blockers.isEmpty()) {
                out.append(" — ").append(join(blockers));
            } else if (overallStatus == HealthStatus.UNKNOWN) {
                out.append(" — nothing verified");
            }
        }
        out.append(" (").append(getPassCount()).append(" passed, ")
                .append(getWarnCount()).append(getWarnCount() == 1 ? " warning, " : " warnings, ")
                .append(getFailCount()).append(" failed, ")
                .append(getSkippedCount()).append(" skipped)");
        return out.toString();
    }

    /**
     * Summary line plus one indented line per problem (warnings and
     * failures) — the init-time telemetry block in one call:
     * {@code report.problemLines().forEach(telemetry::addLine)}.
     * Passes are counted in the summary, not listed.
     */
    public List<String> problemLines() {
        List<String> lines = new ArrayList<>();
        lines.add(summary());
        for (CheckResult problem : problems()) {
            lines.add("  " + problem.line());
        }
        return lines;
    }

    /** Summary line plus one line per check, for telemetry/log output. */
    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        lines.add(summary());
        for (CheckResult result : results) {
            lines.add(result.line());
        }
        return lines;
    }

    private static String join(List<String> names) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) {
                out.append(", ");
            }
            out.append(names.get(i));
        }
        return out.toString();
    }

    @Override
    public String toString() {
        StringBuilder out = new StringBuilder();
        for (String line : lines()) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(line);
        }
        return out.toString();
    }
}
