package evogen.server.games;

import java.util.Arrays;

/**
 * Interest management for race snapshots (E-NET-2): a per-viewer x car priority accumulator
 * (Glenn Fiedler, "State Synchronization"). Every tick each car's accumulator grows by its weight for this
 * viewer; cars are picked by highest accumulator until the byte budget is used, and picked cars restart at 0.
 * Integers only.
 *
 * <p>Order of picking: (1) the viewer's two nearest cars by track distance — always, so the cars you can
 * actually see never step; (2) any car not sent for {@link #MAX_GAP_TICKS} - 1 ticks (starvation guard,
 * beats the budget); (3) the rest by accumulator while their encoded size still fits the budget.
 */
public final class SnapshotPriority {
    public static final int BASE_WEIGHT = 1;
    public static final int NEAR_WEIGHT = 4, NEAR_PX = 600;
    public static final int AHEAD_ON_SCREEN_WEIGHT = 2, AHEAD_ON_SCREEN_PX = 480;
    public static final int NEIGHBOUR_WEIGHT = 4;
    /** Starvation guard: every car is sent at least once in any window of this many ticks. */
    public static final int MAX_GAP_TICKS = 10;
    public static final int ALWAYS_NEAREST = 2;

    private final int cars;
    private final int[][] acc;
    private final int[][] sinceSent;
    private final int[] order;
    private final long[] keys;

    public SnapshotPriority(int viewers, int cars) {
        this.cars = cars;
        acc = new int[viewers][cars];
        sinceSent = new int[viewers][cars];
        order = new int[cars];
        keys = new long[cars];
        for (int v = 0; v < viewers; v++) reset(v);
    }

    /** Forget a viewer's history (reconnect, start): every car is due at once. */
    public void reset(int viewer) {
        Arrays.fill(acc[viewer], 0);
        Arrays.fill(sinceSent[viewer], MAX_GAP_TICKS);
    }

    /**
     * Weight of one car for one viewer.
     * @param trackDistPx distance along the lap, either direction (>= 0)
     * @param aheadPx forward lap distance from the viewer to the car (0..lap length)
     * @param neighbour the car directly ahead or behind the viewer in the running order
     */
    public static int weight(int trackDistPx, int aheadPx, boolean neighbour) {
        int w = BASE_WEIGHT;
        if (trackDistPx <= NEAR_PX) w += NEAR_WEIGHT;
        if (aheadPx > 0 && aheadPx <= AHEAD_ON_SCREEN_PX) w += AHEAD_ON_SCREEN_WEIGHT;
        if (neighbour) w += NEIGHBOUR_WEIGHT;
        return w;
    }

    /**
     * Picks the cars for this viewer's snapshot this tick.
     * @param weight per car, 0 = not a candidate (absent, or the viewer itself)
     * @param trackDist per car, for the always-sent nearest cars
     * @param cost encoded bytes per car in this snapshot
     * @param budget bytes available for remote cars
     * @return bit i set = send car i
     */
    public int choose(int viewer, int[] weight, int[] trackDist, int[] cost, int budget) {
        int[] a = acc[viewer], since = sinceSent[viewer];
        int candidates = 0;
        for (int c = 0; c < cars; c++) {
            if (weight[c] <= 0) continue;
            a[c] += weight[c];
            order[candidates++] = c;
        }
        int chosen = 0, used = 0;
        for (int k = 0; k < ALWAYS_NEAREST; k++) {
            int best = -1;
            for (int i = 0; i < candidates; i++) {
                int c = order[i];
                if ((chosen & (1 << c)) == 0 && (best < 0 || trackDist[c] < trackDist[best])) best = c;
            }
            if (best < 0) break;
            chosen |= 1 << best;
            used += cost[best];
        }
        for (int i = 0; i < candidates; i++) {
            int c = order[i];
            if ((chosen & (1 << c)) == 0 && since[c] + 1 >= MAX_GAP_TICKS) {
                chosen |= 1 << c;
                used += cost[c];
            }
        }
        // highest accumulator first; ties by car id so the order is deterministic
        for (int i = 0; i < candidates; i++) keys[i] = ((long) -a[order[i]] << 8) | order[i];
        Arrays.sort(keys, 0, candidates);
        for (int i = 0; i < candidates; i++) {
            int c = (int) (keys[i] & 0xFF);
            if ((chosen & (1 << c)) != 0 || used + cost[c] > budget) continue;
            chosen |= 1 << c;
            used += cost[c];
        }
        for (int i = 0; i < candidates; i++) {
            int c = order[i];
            if ((chosen & (1 << c)) != 0) {
                a[c] = 0;
                since[c] = 0;
            } else {
                since[c]++;
            }
        }
        return chosen;
    }
}
