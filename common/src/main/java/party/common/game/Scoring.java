package party.common.game;

import java.util.Map;
import java.util.TreeMap;

/** Board points per minigame placement. */
public final class Scoring {
    private static final int[] POINTS_BY_PLACEMENT = {5, 3, 1}; // 1st, 2nd, 3rd; everyone else 0

    private Scoring() {}

    public static int pointsFor(int placement) {
        if (placement < 1 || placement > POINTS_BY_PLACEMENT.length) return 0;
        return POINTS_BY_PLACEMENT[placement - 1];
    }

    /**
     * Competition ranking: higher score is better, ties share a placement and the next one
     * is skipped (scores 9, 9, 4, 1 give 1, 1, 3, 4). Returns a TreeMap so iteration order is stable.
     */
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
