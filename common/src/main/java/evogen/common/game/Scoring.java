package evogen.common.game;

import java.util.Map;
import java.util.TreeMap;

public final class Scoring {
    private static final int[] POINTS_BY_PLACEMENT = {25, 18, 15, 12, 10, 8, 6, 4, 2, 1};

    private Scoring() {}

    public static int pointsFor(int placement) {
        if (placement < 1 || placement > POINTS_BY_PLACEMENT.length) return 0;
        return POINTS_BY_PLACEMENT[placement - 1];
    }

    public static Map<Integer, Integer> placementsFromScores(Map<Integer, Integer> scoreById) {
        Map<Integer, Integer> placements = new TreeMap<>();
        for (Map.Entry<Integer, Integer> e : scoreById.entrySet()) {
            int better = 0;
            for (int other : scoreById.values()) {
                if (other > e.getValue()) better++;
            }
            placements.put(e.getKey(), better + 1);
        }
        return placements;
    }
}
