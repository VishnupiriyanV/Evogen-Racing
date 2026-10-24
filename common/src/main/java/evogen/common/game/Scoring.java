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

    private static final int[] SPRINT_POINTS_BY_PLACEMENT = {8, 7, 6, 5, 4, 3, 2, 1};

    public static int sprintPointsFor(int placement) {
        if (placement < 1 || placement > SPRINT_POINTS_BY_PLACEMENT.length) return 0;
        return SPRINT_POINTS_BY_PLACEMENT[placement - 1];
    }

    /** Fewest grid places reversed for a sprint, so two drivers still swap. */
    public static final int SPRINT_MIN_REVERSED = 2;

    /**
     * The sprint grid: the qualifying order with its top half (rounded up, at least two) reversed;
     * everyone behind keeps their place.
     */
    public static java.util.List<Integer> reverseTopHalf(java.util.List<Integer> grid) {
        int n = grid.size();
        int reversed = Math.min(n, Math.max(SPRINT_MIN_REVERSED, (n + 1) / 2));
        java.util.List<Integer> out = new java.util.ArrayList<>(grid);
        java.util.Collections.reverse(out.subList(0, reversed));
        return java.util.List.copyOf(out);
    }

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

    /** Constructors' championship: the sum of every driver's points per team (teams without drivers are absent). */
    public static Map<Integer, Integer> teamTotals(Map<Integer, Integer> scoreById, Map<Integer, Integer> teamById) {
        Map<Integer, Integer> totals = new TreeMap<>();
        for (Map.Entry<Integer, Integer> e : teamById.entrySet()) {
            totals.merge(e.getValue(), scoreById.getOrDefault(e.getKey(), 0), Integer::sum);
        }
        return totals;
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
