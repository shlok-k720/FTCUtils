package com.rmsftc.utils.control.sysid;

import com.rmsftc.utils.math.units.basic.PositionUnit;
import com.rmsftc.utils.math.units.basic.VelocityUnit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The samples from one or more SysId tests, ready to fit
 * ({@link SysIdAnalyzer}), export as CSV for graphing, or reload
 * later and fit offline.
 *
 * <pre>
 * String csv = runner.getData().toCsv();
 * SysIdData reloaded = SysIdData.fromCsv(csv, PositionUnit.ticks(560),
 *         VelocityUnit.ticksPerSecond(560));
 * SysIdResult result = SysIdAnalyzer.analyze(reloaded);
 * </pre>
 */
public final class SysIdData {
    private final List<SysIdSample> samples;

    public SysIdData(List<SysIdSample> samples) {
        Objects.requireNonNull(samples, "samples");
        this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
    }

    public List<SysIdSample> getSamples() { return samples; }
    public int size() { return samples.size(); }
    public boolean isEmpty() { return samples.isEmpty(); }

    /** Samples from one test shape/direction only. */
    public SysIdData filter(SysIdTestType type, SysIdDirection direction) {
        List<SysIdSample> kept = new ArrayList<>();
        for (SysIdSample sample : samples) {
            if ((type == null || sample.testType == type)
                    && (direction == null || sample.direction == direction)) {
                kept.add(sample);
            }
        }
        return new SysIdData(kept);
    }

    public boolean hasTest(SysIdTestType type, SysIdDirection direction) {
        return !filter(type, direction).isEmpty();
    }

    /** This data plus another run's samples (e.g. re-running one direction). */
    public SysIdData plus(SysIdData other) {
        Objects.requireNonNull(other, "other");
        List<SysIdSample> all = new ArrayList<>(samples);
        all.addAll(other.samples);
        return new SysIdData(all);
    }

    /**
     * CSV with one row per sample:
     * {@code test,direction,timeSeconds,power,voltage,position,velocity}.
     */
    public String toCsv() {
        StringBuilder csv = new StringBuilder(
                "test,direction,timeSeconds,power,voltage,position,velocity\n");
        for (SysIdSample s : samples) {
            csv.append(s.testType.name()).append(',')
                    .append(s.direction.name()).append(',')
                    .append(format(s.timeSeconds)).append(',')
                    .append(format(s.power)).append(',')
                    .append(format(s.voltage)).append(',')
                    .append(format(s.position)).append(',')
                    .append(format(s.velocity)).append('\n');
        }
        return csv.toString();
    }

    /** Reloads {@link #toCsv()} output; units are supplied because CSV rows are bare numbers. */
    public static SysIdData fromCsv(String csv, PositionUnit positionUnit,
                                    VelocityUnit velocityUnit) {
        Objects.requireNonNull(csv, "csv");
        Objects.requireNonNull(positionUnit, "positionUnit");
        Objects.requireNonNull(velocityUnit, "velocityUnit");
        List<SysIdSample> parsed = new ArrayList<>();
        String[] lines = csv.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.startsWith("test,")) continue;
            String[] parts = line.split(",");
            if (parts.length != 7) {
                throw new IllegalArgumentException(
                        "bad SysId CSV line " + (i + 1) + ": " + line);
            }
            try {
                parsed.add(new SysIdSample(
                        SysIdTestType.valueOf(parts[0].trim()),
                        SysIdDirection.valueOf(parts[1].trim()),
                        Double.parseDouble(parts[2]), Double.parseDouble(parts[3]),
                        Double.parseDouble(parts[4]), Double.parseDouble(parts[5]),
                        Double.parseDouble(parts[6]), positionUnit, velocityUnit));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "bad SysId CSV line " + (i + 1) + ": " + line, e);
            }
        }
        return new SysIdData(parsed);
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.9g", value);
    }
}
