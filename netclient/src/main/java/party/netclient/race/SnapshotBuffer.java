package party.netclient.race;

import party.common.game.race.RaceCodec;
import party.common.game.race.RemoteCar;

/**
 * The last 64 decoded snapshots of the remote cars, by tick (docs/games/30 §7). Used as delta
 * baselines and to draw other cars a little in the past: interpolate between two snapshots,
 * dead-reckon up to 250 ms past the newest one, then freeze.
 */
public final class SnapshotBuffer implements RaceCodec.Baselines {
    public static final int SIZE = 64;
    public static final float MAX_EXTRAPOLATION_TICKS = 7.5f;
    private static final float POS = RemoteCar.POS_SCALE;

    public enum Mode { INTERPOLATING, EXTRAPOLATING, FROZEN, NONE }

    /** A drawable pose: px, y-up, heading in radians. */
    public static final class Pose {
        public float x, y, heading;
        public Mode mode = Mode.NONE;
        public boolean finished;
    }

    private final int[] ticks = new int[SIZE];
    private final RemoteCar[][] cars = new RemoteCar[SIZE][];

    public SnapshotBuffer() {
        java.util.Arrays.fill(ticks, Integer.MIN_VALUE);
    }

    public void add(int tick, RemoteCar[] remotes) {
        ticks[tick & (SIZE - 1)] = tick;
        cars[tick & (SIZE - 1)] = remotes;
    }

    @Override
    public RemoteCar[] remotesAt(int tick) {
        int i = tick & (SIZE - 1);
        return ticks[i] == tick ? cars[i] : null;
    }

    /** Pose of playerId at a (fractional) render tick. Returns false if nothing is known. */
    public boolean sample(int playerId, double renderTick, Pose out) {
        int a = Integer.MIN_VALUE, b = Integer.MAX_VALUE, oldest = Integer.MAX_VALUE;
        for (int i = 0; i < SIZE; i++) {
            int t = ticks[i];
            if (t == Integer.MIN_VALUE || !has(i, playerId)) continue;
            if (t <= renderTick && t > a) a = t;
            if (t > renderTick && t < b) b = t;
            if (t < oldest) oldest = t;
        }
        if (a != Integer.MIN_VALUE && b != Integer.MAX_VALUE) {
            RemoteCar ca = remotesAt(a)[playerId], cb = remotesAt(b)[playerId];
            float t = (float) ((renderTick - a) / (b - a));
            out.x = lerp(ca.qx, cb.qx, t) / POS;
            out.y = lerp(ca.qy, cb.qy, t) / POS;
            out.heading = (ca.qh + wrap8(cb.qh - ca.qh) * t) * (float) (Math.PI * 2 / 256);
            out.mode = Mode.INTERPOLATING;
            out.finished = cb.finished();
            return true;
        }
        if (a != Integer.MIN_VALUE) {
            RemoteCar ca = remotesAt(a)[playerId];
            float dt = (float) (renderTick - a);
            float dtc = Math.min(dt, MAX_EXTRAPOLATION_TICKS);
            out.heading = ca.qh * (float) (Math.PI * 2 / 256);
            float speed = ca.qs / 256f;
            out.x = ca.qx / POS + (float) Math.cos(out.heading) * speed * dtc;
            out.y = ca.qy / POS + (float) Math.sin(out.heading) * speed * dtc;
            out.mode = dt <= MAX_EXTRAPOLATION_TICKS ? Mode.EXTRAPOLATING : Mode.FROZEN;
            out.finished = ca.finished();
            return true;
        }
        if (oldest != Integer.MAX_VALUE) {
            RemoteCar c = remotesAt(oldest)[playerId];
            out.x = c.qx / POS;
            out.y = c.qy / POS;
            out.heading = c.qh * (float) (Math.PI * 2 / 256);
            out.mode = Mode.INTERPOLATING;
            out.finished = c.finished();
            return true;
        }
        out.mode = Mode.NONE;
        return false;
    }

    /** Stored ticks newer than renderTick that include this player (netgraph and F4 bars). */
    public int bufferDepth(int playerId, double renderTick) {
        int n = 0;
        for (int i = 0; i < SIZE; i++) if (ticks[i] != Integer.MIN_VALUE && ticks[i] > renderTick && has(i, playerId)) n++;
        return n;
    }

    /** The newest remote car state for a player, or null. */
    public RemoteCar latest(int playerId) {
        int best = Integer.MIN_VALUE, bi = -1;
        for (int i = 0; i < SIZE; i++) if (ticks[i] > best && has(i, playerId)) { best = ticks[i]; bi = i; }
        return bi < 0 ? null : cars[bi][playerId];
    }

    private boolean has(int i, int playerId) {
        RemoteCar[] row = cars[i];
        return row != null && playerId < row.length && row[playerId] != null && row[playerId].present;
    }

    static int wrap8(int d) {
        return ((d + 128) & 255) - 128;
    }

    private static float lerp(int a, int b, float t) {
        return a + (b - a) * t;
    }
}
