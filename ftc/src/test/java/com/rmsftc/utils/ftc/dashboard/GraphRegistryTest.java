package com.rmsftc.utils.ftc.dashboard;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphRegistryTest {

    @Test
    void keepsOnlyMostRecentPoints() {
        GraphRegistry graphs = new GraphRegistry();
        for (int i = 0; i < GraphRegistry.DEFAULT_MAX_POINTS + 50; i++) {
            graphs.add("rpm", i, 1000 + i);
        }
        List<double[]> points = graphs.points("rpm");
        assertEquals(GraphRegistry.DEFAULT_MAX_POINTS, points.size());
        // Oldest 50 dropped: first kept point is i=50.
        assertEquals(1050, points.get(0)[0], 1e-9);
        assertEquals(50, points.get(0)[1], 1e-9);
        assertEquals(349, points.get(points.size() - 1)[1], 1e-9);
    }

    @Test
    void customCapAndNonFiniteValuesIgnored() {
        GraphRegistry graphs = new GraphRegistry(3);
        graphs.add("amps", 1, 10);
        graphs.add("amps", Double.NaN, 20);
        graphs.add("amps", Double.POSITIVE_INFINITY, 30);
        graphs.add("amps", 2, 40);
        graphs.add("amps", 3, 50);
        graphs.add("amps", 4, 60);
        List<double[]> points = graphs.points("amps");
        assertEquals(3, points.size());
        assertEquals(2, points.get(0)[1], 1e-9);
        assertEquals(4, points.get(2)[1], 1e-9);
    }

    @Test
    void seriesNamesClearAndJson() {
        GraphRegistry graphs = new GraphRegistry();
        graphs.add("rpm", 3200, 1000);
        graphs.add("rpm", 3215.5, 1020);
        graphs.add("amps", 4, 1000);

        assertEquals(2, graphs.seriesNames().size());
        assertEquals("rpm", graphs.seriesNames().get(0));
        assertTrue(graphs.points("missing").isEmpty());

        String json = graphs.toJson();
        assertTrue(json.contains("\"rpm\":[[1000,3200],[1020,3215.5]]"), json);
        assertTrue(json.contains("\"amps\":[[1000,4]]"), json);

        graphs.clear("rpm");
        assertEquals(1, graphs.seriesNames().size());
        graphs.clear();
        assertTrue(graphs.seriesNames().isEmpty());
        assertEquals("{\"series\":{}}", graphs.toJson());
    }
}
