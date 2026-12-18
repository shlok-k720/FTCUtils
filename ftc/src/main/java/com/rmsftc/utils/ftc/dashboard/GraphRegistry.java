package com.rmsftc.utils.ftc.dashboard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Time-series data for dashboard graphs.
 *
 * <p>Feed it from robot code, e.g. {@code graphs.add("rpm", shooter.rpm())}
 * once per loop; the dashboard page polls {@link #toJson()} and draws one
 * line per series. Each series keeps only its most recent
 * {@link #DEFAULT_MAX_POINTS} points (older points are dropped), so memory
 * stays bounded no matter how long the OpMode runs, and at most
 * {@link #DEFAULT_MAX_SERIES} distinct series are kept (points for a
 * new series past the cap are ignored until a series is cleared).
 * Non-finite values and timestamps (NaN/Infinity) are ignored rather
 * than graphed. Points are kept sorted by timestamp: an out-of-order
 * point is inserted at its timestamp position (after any points with
 * the same timestamp), so a late sample does not draw a backwards
 * line; if the series is full, inserting an old point may drop it
 * again immediately as the oldest point.
 *
 * <p>{@link #toJson()} shape:
 * <pre>{@code
 * {"series":{"rpm":[[1718000000000,3200],[1718000000020,3215]],"amps":[...]}}
 * }</pre>
 * Each point is {@code [timestampMs, value]}. All methods are thread-safe.
 */
public class GraphRegistry {

    /** Points kept per series by the default constructor. */
    public static final int DEFAULT_MAX_POINTS = 300;

    /** Distinct series kept by the default constructor. */
    public static final int DEFAULT_MAX_SERIES = 128;

    private final int maxPoints;
    private final int maxSeries;
    private final Object lock = new Object();
    // Series name -> points, sorted by timestamp (oldest first).
    // Guarded by lock.
    private final Map<String, List<double[]>> series = new LinkedHashMap<>();

    public GraphRegistry() {
        this(DEFAULT_MAX_POINTS, DEFAULT_MAX_SERIES);
    }

    /** @param maxPoints points kept per series; must be positive */
    public GraphRegistry(int maxPoints) {
        this(maxPoints, DEFAULT_MAX_SERIES);
    }

    /**
     * @param maxPoints points kept per series; must be positive
     * @param maxSeries distinct series kept; must be positive. Points
     *                  for a new series past the cap are ignored
     *                  (existing series are never evicted to make
     *                  room); {@link #clear(String)} frees a slot.
     */
    public GraphRegistry(int maxPoints, int maxSeries) {
        if (maxPoints <= 0) {
            throw new IllegalArgumentException("maxPoints must be positive, was " + maxPoints);
        }
        if (maxSeries <= 0) {
            throw new IllegalArgumentException("maxSeries must be positive, was " + maxSeries);
        }
        this.maxPoints = maxPoints;
        this.maxSeries = maxSeries;
    }

    public int maxPoints() {
        return maxPoints;
    }

    public int maxSeries() {
        return maxSeries;
    }

    /** Number of distinct series currently held. */
    public int seriesCount() {
        synchronized (lock) {
            return series.size();
        }
    }

    /** Adds a point stamped with the current wall-clock time. */
    public void add(String seriesName, double value) {
        add(seriesName, value, System.currentTimeMillis());
    }

    /**
     * Adds a point with an explicit timestamp (milliseconds; any epoch,
     * as long as one series uses one clock consistently).
     */
    public void add(String seriesName, double value, double timestampMs) {
        if (seriesName == null || seriesName.isEmpty()) return;
        if (Double.isNaN(value) || Double.isInfinite(value)) return;
        if (Double.isNaN(timestampMs) || Double.isInfinite(timestampMs)) return;
        synchronized (lock) {
            List<double[]> points = series.get(seriesName);
            if (points == null) {
                if (series.size() >= maxSeries) return;
                points = new ArrayList<>();
                series.put(seriesName, points);
            }
            double[] point = new double[]{timestampMs, value};
            int last = points.size() - 1;
            if (last < 0 || points.get(last)[0] <= timestampMs) {
                // In-order (the normal per-loop case): append.
                points.add(point);
            } else {
                // Out-of-order: binary-search the insertion point,
                // after any points sharing this timestamp.
                int lo = 0;
                int hi = points.size();
                while (lo < hi) {
                    int mid = (lo + hi) >>> 1;
                    if (points.get(mid)[0] <= timestampMs) {
                        lo = mid + 1;
                    } else {
                        hi = mid;
                    }
                }
                points.add(lo, point);
            }
            while (points.size() > maxPoints) {
                points.remove(0);
            }
        }
    }

    /** Series names, in the order they were first added to. */
    public List<String> seriesNames() {
        synchronized (lock) {
            return Collections.unmodifiableList(new ArrayList<>(series.keySet()));
        }
    }

    /**
     * Copy of one series' points, oldest first; each point is
     * {@code [timestampMs, value]}. Empty list for an unknown series.
     */
    public List<double[]> points(String seriesName) {
        synchronized (lock) {
            List<double[]> points = series.get(seriesName);
            if (points == null) return Collections.emptyList();
            List<double[]> copy = new ArrayList<>(points.size());
            for (double[] point : points) {
                copy.add(new double[]{point[0], point[1]});
            }
            return Collections.unmodifiableList(copy);
        }
    }

    /** Drops every series. */
    public void clear() {
        synchronized (lock) {
            series.clear();
        }
    }

    /** Drops one series (unknown names are ignored). */
    public void clear(String seriesName) {
        synchronized (lock) {
            series.remove(seriesName);
        }
    }

    /** All series as JSON; see class docs for the shape. */
    public String toJson() {
        Map<String, List<double[]>> snapshot = new LinkedHashMap<>();
        synchronized (lock) {
            for (Map.Entry<String, List<double[]>> entry : series.entrySet()) {
                snapshot.put(entry.getKey(), new ArrayList<>(entry.getValue()));
            }
        }
        StringBuilder sb = new StringBuilder("{\"series\":{");
        boolean firstSeries = true;
        for (Map.Entry<String, List<double[]>> entry : snapshot.entrySet()) {
            if (!firstSeries) sb.append(',');
            firstSeries = false;
            sb.append('"').append(Json.escape(entry.getKey())).append("\":[");
            List<double[]> points = entry.getValue();
            for (int i = 0; i < points.size(); i++) {
                if (i > 0) sb.append(',');
                double[] point = points.get(i);
                sb.append('[')
                        .append(ConfigRegistry.numberJson(point[0]))
                        .append(',')
                        .append(ConfigRegistry.numberJson(point[1]))
                        .append(']');
            }
            sb.append(']');
        }
        sb.append("}}");
        return sb.toString();
    }
}
