package party.netclient.hunt;

import party.common.game.hunt.HuntCodec;
import party.common.game.hunt.HuntSnapshot;

public final class HuntSnapshots {
    public static final int SIZE = 64;
    private static final int MAX_GAP_TICKS = 6;
    private static final float POS = HuntCodec.POS_SCALE;
    private static final float TURN = (float) (Math.PI * 2 / 256);

    public static final class Pose {
        public float x, y, heading;
        public int flags;
        public boolean interpolated;
    }

    private final HuntSnapshot[] ring = new HuntSnapshot[SIZE];
    private HuntSnapshot latest;

    public void add(HuntSnapshot s) {
        ring[s.serverTick & (SIZE - 1)] = s;
        if (latest == null || s.serverTick > latest.serverTick) latest = s;
    }

    public HuntSnapshot latest() { return latest; }

    public HuntSnapshot at(int tick) {
        HuntSnapshot s = ring[tick & (SIZE - 1)];
        return s != null && s.serverTick == tick ? s : null;
    }

    public boolean sample(int playerId, double renderTick, Pose out) {
        HuntSnapshot a = null, b = null, oldest = null;
        for (HuntSnapshot s : ring) {
            if (s == null) continue;
            if (s.serverTick <= renderTick && (a == null || s.serverTick > a.serverTick)) a = s;
            if (s.serverTick > renderTick && (b == null || s.serverTick < b.serverTick)) b = s;
            if (oldest == null || s.serverTick < oldest.serverTick) oldest = s;
        }
        if (a == null) a = oldest;
        if (a == null) return false;
        int ia = a.indexOf(playerId);
        if (ia < 0) return false;
        int ib = b != null && b != a && b.serverTick - a.serverTick <= MAX_GAP_TICKS ? b.indexOf(playerId) : -1;
        if (ib >= 0) {
            float t = (float) Math.max(0, Math.min(1, (renderTick - a.serverTick) / (b.serverTick - a.serverTick)));
            out.x = lerp(a.qx[ia], b.qx[ib], t) / POS;
            out.y = lerp(a.qy[ia], b.qy[ib], t) / POS;
            out.heading = (a.qh[ia] + wrap8(b.qh[ib] - a.qh[ia]) * t) * TURN;
            out.flags = b.flags[ib];
            out.interpolated = true;
        } else {
            out.x = a.qx[ia] / POS;
            out.y = a.qy[ia] / POS;
            out.heading = a.qh[ia] * TURN;
            out.flags = a.flags[ia];
            out.interpolated = false;
        }
        return true;
    }

    public int depth(double renderTick) {
        int n = 0;
        for (HuntSnapshot s : ring) if (s != null && s.serverTick > renderTick) n++;
        return n;
    }

    static int wrap8(int d) {
        return ((d + 128) & 255) - 128;
    }

    private static float lerp(int a, int b, float t) {
        return a + (b - a) * t;
    }
}
