package party.server.replay;

import party.common.game.GameConstants;
import party.common.game.hill.DiscState;

public final class WorldHistory {
    public static final int SIZE = 32;
    public static final int MAX_REWIND_TICKS = 15;
    private static final long MICROS_PER_SECOND = 1_000_000L;

    private final int players;
    private final int[] ticks = new int[SIZE];
    private final int[][] xs, ys;
    private final boolean[][] active;

    public WorldHistory(int players) {
        this.players = players;
        xs = new int[SIZE][players];
        ys = new int[SIZE][players];
        active = new boolean[SIZE][players];
        java.util.Arrays.fill(ticks, Integer.MIN_VALUE);
    }

    public void record(int tick, DiscState[] discs) {
        int i = tick & (SIZE - 1);
        ticks[i] = tick;
        for (int p = 0; p < players; p++) {
            DiscState d = p < discs.length ? discs[p] : null;
            active[i][p] = d != null && !d.respawning();
            xs[i][p] = d != null ? d.x : 0;
            ys[i][p] = d != null ? d.y : 0;
        }
    }

    public boolean has(int tick) {
        return ticks[tick & (SIZE - 1)] == tick;
    }

    public boolean active(int tick, int playerId) {
        return has(tick) && playerId < players && active[tick & (SIZE - 1)][playerId];
    }

    public int x(int tick, int playerId) { return xs[tick & (SIZE - 1)][playerId]; }
    public int y(int tick, int playerId) { return ys[tick & (SIZE - 1)][playerId]; }

    public static int rewindTicks(long rttMicros, int interpDelayTicks) {
        long tickMicros = MICROS_PER_SECOND / GameConstants.TICK_HZ;
        long micros = Math.max(0, rttMicros) + interpDelayTicks * tickMicros;
        long t = (micros + tickMicros / 2) / tickMicros;
        return (int) Math.max(0, Math.min(MAX_REWIND_TICKS, t));
    }
}
