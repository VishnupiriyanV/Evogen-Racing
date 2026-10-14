package party.netclient.hunt;

import party.common.game.hunt.HuntCodec;
import party.common.game.hunt.HuntSnapshot;

/**
 * The last 64 Shadow Hunt snapshots by tick, and interpolation of the other players a little in
 * the past. Unlike the race buffer, absence matters: a player missing from the snapshot at the
 * render time is out of sight and is not drawn. Positions are interpolated only between two
 * consecutive stored snapshots that both contain the player, so someone who vanishes behind a wall
 * and reappears elsewhere never slides through the wall.
 */
public final class HuntSnapshots {
    public static final int SIZE = 64;
    /** Do not interpolate across a hole longer than this (lost packets): hold the older pose. */
    private static final int MAX_GAP_TICKS = 6;
    private static final float POS = HuntCodec.POS_SCALE;
    private static final float TURN = (float) (Math.PI * 2 / 256);

    /** A drawable pose: px, y-up, heading in radians. */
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

    /**
     * Pose of playerId at a fractional render tick. Returns false if this player was not visible to
     * me at that time (or nothing is stored yet).
     */
    public boolean sample(int playerId, double renderTick, Pose out) {
        HuntSnapshot a = null, b = null, oldest = null;
        for (HuntSnapshot s : ring) {
            if (s == null) continue;
            if (s.serverTick <= renderTick && (a == null || s.serverTick > a.serverTick)) a = s;
            if (s.serverTick > renderTick && (b == null || s.serverTick < b.serverTick)) b = s;
            if (oldest == null || s.serverTick < oldest.serverTick) oldest = s;
        }
        if (a == null) a = oldest; // render time older than everything stored: show the oldest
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

    /** Stored snapshots newer than renderTick (netgraph: the interpolation buffer depth). */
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
