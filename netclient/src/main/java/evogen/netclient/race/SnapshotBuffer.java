package evogen.netclient.race;

import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.RemoteCar;

public final class SnapshotBuffer implements RaceCodec.Baselines {
    public static final int SIZE = 64;
    public static final float MAX_EXTRAPOLATION_TICKS = 7.5f;
    /**
     * With priority snapshots (E-NET-2) a far car may arrive only every few ticks; it may dead-reckon across its
     * own update interval plus one tick before freezing, up to this cap.
     */
    public static final float MAX_ADAPTIVE_EXTRAPOLATION_TICKS = 12f;
    private static final float POS = RemoteCar.POS_SCALE;

    public enum Mode { INTERPOLATING, EXTRAPOLATING, FROZEN, NONE }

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

    public boolean sample(int playerId, double renderTick, Pose out) {
        int a = Integer.MIN_VALUE, a2 = Integer.MIN_VALUE, b = Integer.MAX_VALUE, oldest = Integer.MAX_VALUE;
        for (int i = 0; i < SIZE; i++) {
            int t = ticks[i];
            if (t == Integer.MIN_VALUE || !has(i, playerId)) continue;
            if (t <= renderTick && t > a) {
                a2 = a;
                a = t;
            } else if (t <= renderTick && t > a2) {
                a2 = t;
            }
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
            float limit = extrapolationLimit(a, a2);
            float dtc = Math.min(dt, limit);
            out.heading = ca.qh * (float) (Math.PI * 2 / 256);
            float speed = ca.qs / 256f;
            out.x = ca.qx / POS + (float) Math.cos(out.heading) * speed * dtc;
            out.y = ca.qy / POS + (float) Math.sin(out.heading) * speed * dtc;
            out.mode = dt <= limit ? Mode.EXTRAPOLATING : Mode.FROZEN;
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

    /** Cars are interpolated between their own samples; the dead-reckoning limit follows their own update rate. */
    static float extrapolationLimit(int newest, int previous) {
        if (previous == Integer.MIN_VALUE) return MAX_EXTRAPOLATION_TICKS;
        return Math.max(MAX_EXTRAPOLATION_TICKS, Math.min(MAX_ADAPTIVE_EXTRAPOLATION_TICKS, newest - previous + 1f));
    }

    /**
     * Where a remote car is on server tick {@code tick} as far as we know (E-NET-6): its newest stored sample at
     * or before that tick, dead-reckoned along its heading at its speed for the gap (capped like extrapolation).
     * Written into {@code out} as a CarState (Q16.16) for CarCollisions. False when the car was never seen.
     */
    public boolean poseAtTick(int playerId, int tick, CarState out) {
        int best = Integer.MIN_VALUE, bi = -1;
        for (int i = 0; i < SIZE; i++) {
            int t = ticks[i];
            if (t != Integer.MIN_VALUE && t <= tick && t > best && has(i, playerId)) { best = t; bi = i; }
        }
        if (bi < 0) return false;
        RemoteCar c = cars[bi][playerId];
        double heading = c.qh * (Math.PI * 2 / 256);
        double ahead = c.qs / 256.0 * Math.min(tick - best, MAX_EXTRAPOLATION_TICKS) * 65536.0;
        out.x = (c.qx << RemoteCar.POS_SHIFT) + (int) Math.round(Math.cos(heading) * ahead);
        out.y = (c.qy << RemoteCar.POS_SHIFT) + (int) Math.round(Math.sin(heading) * ahead);
        out.heading = (c.qh << 8) & 0xFFFF;
        out.speed = c.qs << 8;
        out.lat = 0;
        out.finished = c.finished();
        return true;
    }

    public int bufferDepth(int playerId, double renderTick) {
        int n = 0;
        for (int i = 0; i < SIZE; i++) if (ticks[i] != Integer.MIN_VALUE && ticks[i] > renderTick && has(i, playerId)) n++;
        return n;
    }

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
