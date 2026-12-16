package com.rmsftc.utils.logger;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Metadata for one logging session (usually one OpMode run): when it
 * started, which OpMode, software versions, battery voltage where the
 * caller can supply it, and any extra details. {@link FileLogSystem}
 * writes it as a {@code #}-prefixed header at the top of the log file
 * and can name the file after it, so a folder of logs from a whole
 * event stays readable weeks later:
 *
 * <pre>
 * # FTCUtils log session
 * # started: 2026-12-15 21:37:04.123
 * # opMode: RedAuto
 * # batteryVoltage: 13.02 V
 * # version.ftcSdk: 12.0.0
 * # version.app: 1.4.2
 * </pre>
 * in a file named {@code 2026-12-15_213704_RedAuto.log}.
 *
 * <p>Core stays pure JVM, so it cannot read the battery or the FTC SDK
 * version itself — the ftc module's {@code LogSinks.session(...)}
 * fills those in from the {@code HardwareMap}; pure-JVM callers use
 * the {@link Builder} directly and supply whatever they know. Every
 * field except the OpMode name is optional and simply omitted from
 * the header when absent.
 */
public final class LogSession {
    private final String opModeName;
    private final long startedAtMs;
    private final Double batteryVoltage;
    private final Map<String, String> versions;
    private final Map<String, String> details;

    private LogSession(Builder builder) {
        this.opModeName = builder.opModeName;
        this.startedAtMs = builder.startedAtMs;
        this.batteryVoltage = builder.batteryVoltage;
        this.versions = Collections.unmodifiableMap(
                new LinkedHashMap<>(builder.versions));
        this.details = Collections.unmodifiableMap(
                new LinkedHashMap<>(builder.details));
    }

    /** A session for {@code opModeName} starting now, nothing else known. */
    public LogSession(String opModeName) {
        this(new Builder(opModeName));
    }

    public static Builder builder(String opModeName) {
        return new Builder(opModeName);
    }

    public String getOpModeName() {
        return opModeName;
    }

    /** Session start, Unix epoch milliseconds. */
    public long getStartedAtMs() {
        return startedAtMs;
    }

    /** Battery voltage at session start, or null when not supplied. */
    public Double getBatteryVoltage() {
        return batteryVoltage;
    }

    /** Version entries (name to version), in insertion order. */
    public Map<String, String> getVersions() {
        return versions;
    }

    /** Extra detail entries, in insertion order. */
    public Map<String, String> getDetails() {
        return details;
    }

    /**
     * The header lines for the top of a log file, each starting with
     * {@code "# "} so line-oriented parsers can skip them.
     */
    public List<String> headerLines() {
        List<String> lines = new ArrayList<>();
        lines.add("# FTCUtils log session");
        lines.add("# started: " + new SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                .format(new Date(startedAtMs)));
        lines.add("# opMode: " + opModeName);
        if (batteryVoltage != null) {
            lines.add("# batteryVoltage: "
                    + String.format(Locale.US, "%.2f", batteryVoltage) + " V");
        }
        for (Map.Entry<String, String> e : versions.entrySet()) {
            lines.add("# version." + e.getKey() + ": " + e.getValue());
        }
        for (Map.Entry<String, String> e : details.entrySet()) {
            lines.add("# " + e.getKey() + ": " + e.getValue());
        }
        return lines;
    }

    /**
     * Per-OpMode file name for this session:
     * {@code yyyy-MM-dd_HHmmss_<OpMode>.log}, with the OpMode name
     * sanitized to filename-safe characters. Sorting a directory of
     * these names sorts by start time.
     */
    public String fileName() {
        return fileName(".log");
    }

    /** Like {@link #fileName()} with a different extension (e.g. ".csv"). */
    public String fileName(String extension) {
        Objects.requireNonNull(extension, "extension");
        String stamp = new SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US)
                .format(new Date(startedAtMs));
        return stamp + "_" + sanitizeFileComponent(opModeName) + extension;
    }

    /** This session's log file inside {@code directory}. */
    public File fileIn(File directory) {
        return new File(Objects.requireNonNull(directory, "directory"), fileName());
    }

    /**
     * Makes {@code name} safe as one filename component: anything that
     * is not a letter, digit, dot, dash, or underscore becomes an
     * underscore, runs of underscores collapse, and the result is
     * trimmed and capped at 64 characters. An all-punctuation name
     * becomes {@code "OpMode"}.
     */
    public static String sanitizeFileComponent(String name) {
        Objects.requireNonNull(name, "name");
        StringBuilder out = new StringBuilder();
        boolean lastUnderscore = true; // also trims leading underscores
        for (int i = 0; i < name.length() && out.length() < 64; i++) {
            char c = name.charAt(i);
            boolean safe = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-';
            if (safe) {
                out.append(c);
                lastUnderscore = false;
            } else if (!lastUnderscore) {
                out.append('_');
                lastUnderscore = true;
            }
        }
        // Trim a trailing underscore/dot left by the cap or the name.
        while (out.length() > 0) {
            char last = out.charAt(out.length() - 1);
            if (last == '_' || last == '.') {
                out.deleteCharAt(out.length() - 1);
            } else {
                break;
            }
        }
        return out.length() == 0 ? "OpMode" : out.toString();
    }

    /** Fluent builder; only the OpMode name is required. */
    public static final class Builder {
        private final String opModeName;
        private long startedAtMs = System.currentTimeMillis();
        private Double batteryVoltage;
        private final Map<String, String> versions = new LinkedHashMap<>();
        private final Map<String, String> details = new LinkedHashMap<>();

        public Builder(String opModeName) {
            this.opModeName = Objects.requireNonNull(opModeName, "opModeName");
        }

        public Builder startedAtMs(long startedAtMs) {
            this.startedAtMs = startedAtMs;
            return this;
        }

        /** Battery voltage in volts, where the caller can read it. */
        public Builder batteryVoltage(double volts) {
            this.batteryVoltage = volts;
            return this;
        }

        /** A software version, e.g. {@code version("app", "1.4.2")}. */
        public Builder version(String name, String version) {
            versions.put(Objects.requireNonNull(name, "name"),
                    Objects.requireNonNull(version, "version"));
            return this;
        }

        /** Any other header detail, e.g. {@code detail("alliance", "RED")}. */
        public Builder detail(String name, String value) {
            details.put(Objects.requireNonNull(name, "name"),
                    Objects.requireNonNull(value, "value"));
            return this;
        }

        public LogSession build() {
            return new LogSession(this);
        }
    }
}
