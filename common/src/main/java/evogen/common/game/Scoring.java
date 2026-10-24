package evogen.common.game;

import java.util.Map;
import java.util.TreeMap;

public final class Scoring {
    private static final int[] POINTS_BY_PLACEMENT = {25, 18, 15, 12, 10, 8, 6, 4, 2, 1};
    /** One extra point for the fastest race lap, only if that driver is classified in the points. */
    public static final int FASTEST_LAP_BONUS = 1;
    public static final int FASTEST_LAP_MAX_PLACE = 10;
    /** Same value as {@code SessionCodec.NO_LAP}: no completed lap. */
    private static final int NO_LAP = 0xFFFF;

    private Scoring() {}

    public static int pointsFor(int placement) {
        if (placement < 1 || placement > POINTS_BY_PLACEMENT.length) return 0;
        return POINTS_BY_PLACEMENT[placement - 1];
    }

    /**
     * The driver who earns the fastest-lap point, or -1. Equal best laps go to the better-placed
     * driver, then the lower id, so server and client always agree.
     */
    public static int fastestLapBonusHolder(Map<Integer, Integer> placementById, Map<Integer, Integer> bestLapById) {
        int who = -1, best = NO_LAP, bestPlace = Integer.MAX_VALUE;
        for (Map.Entry<Integer, Integer> e : new TreeMap<>(bestLapById).entrySet()) {
            int lap = e.getValue();
            int place = placementById.getOrDefault(e.getKey(), Integer.MAX_VALUE);
            if (lap >= NO_LAP) continue;
            if (lap < best || (lap == best && place < bestPlace)) {
                who = e.getKey();
                best = lap;
                bestPlace = place;
            }
        }
        return who >= 0 && bestPlace <= FASTEST_LAP_MAX_PLACE ? who : -1;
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
