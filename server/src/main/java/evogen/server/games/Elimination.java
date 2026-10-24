package evogen.server.games;

import java.util.ArrayList;
import java.util.List;
import evogen.common.game.GameConstants;

/**
 * Elimination mode (--mode=elimination, races and sprints only): every time the leader completes a
 * lap from {@link #FIRST_ELIMINATION_LAP} on, the last car still running is out. Out cars leave the
 * track; the classification puts them behind everyone else, the first car out last.
 */
final class Elimination {
    /** The opening lap is free: the first car goes out when the leader completes lap 2. */
    static final int FIRST_ELIMINATION_LAP = 2;

    private final boolean[] out = new boolean[GameConstants.MAX_PLAYERS];
    private final List<Integer> order = new ArrayList<>();
    private int lapsJudged = FIRST_ELIMINATION_LAP - 1;

    boolean isOut(int id) { return id >= 0 && id < out.length && out[id]; }

    /** Players in the order they went out (first out first). */
    List<Integer> order() { return order; }

    /** True once per lap number: the first car to complete lap {@code lap} (the leader) triggers it. */
    boolean leaderCompleted(int lap) {
        if (lap <= lapsJudged) return false;
        lapsJudged = lap;
        return true;
    }

    void eliminate(int id) {
        out[id] = true;
        order.add(id);
    }

    /** Index in the elimination order (0 = first out), or -1 if still in. */
    int index(int id) { return order.indexOf(id); }
}
