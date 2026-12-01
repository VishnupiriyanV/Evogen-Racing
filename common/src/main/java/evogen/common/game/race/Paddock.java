package evogen.common.game.race;

import evogen.common.math.FixedTrig;

/**
 * The qualifying paddock beside the start/finish straight: a pit lane from the road edge to where the barrier
 * stands elsewhere, then a row of garages behind it (the barrier is open along the paddock). Two cars share a
 * garage; they start inside it nose towards the lane and drive out onto the circuit. The front garage ends
 * {@link #FRONT_MARGIN} px before the line; on a short straight the row slides on past the line. It goes on the
 * side of the straight with more room and follows the road while it bends less than {@link #MAX_BEND_DEG}.
 * Integer-only like the rest of the track code, so every machine builds the same paddock.
 */
public final class Paddock {
    private Paddock() {}

    /**
     * Pit lane: road edge to garage fronts. The pit wall, a fast lane and a working lane in front of the garages (it was
     * the barrier gap, 38 px, and with the pit wall in it the lane was congested).
     */
    public static final int LANE = 52;
    /** Garages (one world unit = 20 px, so a Kenney pits module at scale 2): this wide along the road, this deep. */
    public static final int GARAGE_WIDTH = 80, GARAGE_DEPTH = 26;   // 17 m wide at real scale (4.8 px/m)
    /** Lane plus garages, from the road edge to the garages' back wall. */
    public static final int DEPTH = LANE + GARAGE_DEPTH;
    public static final int CARS_PER_GARAGE = 2;
    /**
     * The pit wall: it stands this far past the road edge along the garage row (the lane's two ends, in front of the
     * offices, are the entry and the exit). Cars on the track keep BARRIER_CLEARANCE_PX off it, cars in the lane
     * {@link #PIT_WALL_LANE_CLEAR} (the teams' stands are on the lane side). A car moves at most 6 px a tick, less than
     * the gap between the two faces, so nothing passes through it; below 2 px/tick a car turns on a 29 px circle, so it
     * can turn out of its garage into the lane before the wall.
     */
    public static final int PIT_WALL = 8, PIT_WALL_LANE_CLEAR = 12;
    /** The two cars of a garage stand this far either side of its middle (12 px wide cars, 28 px between). */
    static final int CAR_SPREAD = 20;
    /** The front garage ends this far before the line; the area reaches this far past the end garages (offices). */
    static final int FRONT_MARGIN = 24;
    /** The paddock reaches this far past the end garages (the offices; the pit lane's entry and exit). */
    public static final int END_MARGIN = 400;   // 83 m of pit road before the first garage and after the last
    static final int MAX_REACH = 3000;
    static final int STEP = 20;
    static final int MAX_BEND_DEG = 25;
    /** cos 25° × 1000: segments bending more than this from the line's direction end the straight. */
    private static final int MAX_BEND_COS_MILLI = 906;
    private static final int NEIGHBOUR_SEGMENTS = 2;
    /** Other road must stay this far beyond the garages' back wall (besides its own half-width). */
    static final int OTHER_ROAD_MARGIN = 8;
    /** How far a garage moves back at a time until its cars clear the ones already placed. */
    static final int KINK_STEP = 4;
    private static final int QUARTER_TURN = 16384;
    /**
     * Qualifying from the garages: slot s may leave this many ticks after lights out times s (1.5 s apart), so the
     * cars come out one after another instead of all at once. The server zeroes a car's inputs until then.
     */
    public static final int RELEASE_GAP_TICKS = 45;

    public static int releaseTick(int slot) {
        return slot * RELEASE_GAP_TICKS;
    }

    /**
     * Returns {areaXs, areaYs, slotXs, slotYs, slotHeadings, garageXs, garageYs, {side, garageCount}}: the area
     * polyline runs down the middle of lane plus garages; garage points are the middle of each garage's open front.
     * Null when the straight has no room for a garage per {@link #CARS_PER_GARAGE} slots on either side.
     */
    static int[][] build(Track t, int slots) {
        int n = t.xs.length;
        long[] len = new long[n];
        for (int i = 0; i < n; i++) len[i] = Math.max(1, segLen(t, i));
        int seg0 = t.nearestSegment(t.cpX[0], t.cpY[0]);
        long dx0 = dx(t, seg0), dy0 = dy(t, seg0);
        long along0 = clamp(((long) (t.cpX[0] - t.xs[seg0]) * dx0 + (long) (t.cpY[0] - t.ys[seg0]) * dy0) / len[seg0], 0, len[seg0]);

        long back = along0;
        int first = seg0;
        for (int k = 1; k < n / 2 && back < MAX_REACH; k++) {
            int i = Math.floorMod(seg0 - k, n);
            if (!straightOn(t, i, dx0, dy0, len[seg0], len[i])) break;
            back += len[i];
            first = i;
        }
        long fwd = len[seg0] - along0;
        int last = seg0;
        for (int k = 1; k < n / 2 && fwd < MAX_REACH; k++) {
            int i = (seg0 + k) % n;
            if (!straightOn(t, i, dx0, dy0, len[seg0], len[i])) break;
            fwd += len[i];
            last = i;
        }
        int garages = (slots + CARS_PER_GARAGE - 1) / CARS_PER_GARAGE;
        long need = 2L * END_MARGIN + (long) garages * GARAGE_WIDTH;
        // the row ends just before the line; on a short straight it slides forward past the line instead
        long front = Math.min(fwd - END_MARGIN, -FRONT_MARGIN + Math.max(0, need - back));
        if (front + END_MARGIN > fwd) return null;

        int[][] best = null;
        long bestClear = -1;
        long carOff = t.halfWidth + LANE + GARAGE_DEPTH / 2, frontOff = t.halfWidth + LANE, mid = t.halfWidth + DEPTH / 2;
        for (int side = 1; side >= -1; side -= 2) {
            int[] sx = new int[slots], sy = new int[slots], sh = new int[slots];
            int[] gx = new int[garages], gy = new int[garages];
            CarState[] placed = new CarState[slots];
            long at = front - GARAGE_WIDTH / 2;
            boolean fits = true;
            for (int g = 0; g < garages && fits; g++) {
                int a = g * CARS_PER_GARAGE, b = Math.min(slots, a + CARS_PER_GARAGE);
                // a garage whose cars would touch the ones already placed (where the straight kinks) moves back
                while (true) {
                    // the garage's cars side by side along its own direction, so a kink cannot squeeze them together
                    int dir = angleOf(t, len, seg0, along0, at);
                    int[] c = pointAt(t, len, seg0, along0, at, carOff * side);
                    for (int s = a; s < b; s++) {
                        long spread = s == a ? CAR_SPREAD : -CAR_SPREAD;
                        if (placed[s] == null) placed[s] = new CarState();
                        placed[s].x = (c[0] << 16) + (int) (spread * FixedTrig.cos(dir));
                        placed[s].y = (c[1] << 16) + (int) (spread * FixedTrig.sin(dir));
                        placed[s].heading = (dir - side * QUARTER_TURN) & 0xFFFF;
                    }
                    if (!touchesAny(placed, a, b) || at < -back) break;
                    at -= KINK_STEP;
                }
                if (at - GARAGE_WIDTH / 2 - END_MARGIN < -back) fits = false;
                for (int s = a; s < b; s++) {
                    sx[s] = placed[s].x >> 16;
                    sy[s] = placed[s].y >> 16;
                    sh[s] = placed[s].heading;
                }
                int[] f = pointAt(t, len, seg0, along0, at, frontOff * side);
                gx[g] = f[0];
                gy[g] = f[1];
                if (g + 1 < garages) at -= GARAGE_WIDTH;
            }
            if (!fits) continue;
            long rear = at - GARAGE_WIDTH / 2 - END_MARGIN, end = front + END_MARGIN;
            int count = (int) ((end - rear) / STEP) + 1;
            int[] px = new int[count], py = new int[count];
            long clear = Long.MAX_VALUE;
            for (int k = 0; k < count; k++) {
                long d = Math.min(rear + (long) k * STEP, end);
                int[] p = pointAt(t, len, seg0, along0, d, mid * side);
                px[k] = p[0];
                py[k] = p[1];
                int[] wall = pointAt(t, len, seg0, along0, d, (t.halfWidth + DEPTH) * (long) side);
                clear = Math.min(clear, clearance(t, wall[0], wall[1], first, last));
                if (wall[0] < 0 || wall[1] < 0 || wall[0] > t.worldW || wall[1] > t.worldH) clear = -1;
            }
            if (clear >= t.halfWidth + OTHER_ROAD_MARGIN && clear > bestClear) {
                bestClear = clear;
                best = new int[][] {px, py, sx, sy, sh, gx, gy, {side, garages}};
            }
        }
        return best;
    }

    private static boolean touchesAny(CarState[] placed, int from, int to) {
        for (int s = from; s < to; s++) {
            for (int o = 0; o < from; o++) if (CarCollisions.overlap(placed[o], placed[s])) return true;
        }
        return false;
    }

    /** Binary angle of the road's direction {@code dist} px from the line (integer search on FixedTrig). */
    private static int angleOf(Track t, long[] len, int seg0, long along0, long dist) {
        int n = t.xs.length, seg = seg0;
        long pos = along0 + dist;
        while (pos < 0) {
            seg = Math.floorMod(seg - 1, n);
            pos += len[seg];
        }
        while (pos > len[seg]) {
            pos -= len[seg];
            seg = (seg + 1) % n;
        }
        long x = dx(t, seg), y = dy(t, seg);
        int best = 0;
        long bestDot = Long.MIN_VALUE;
        for (int a = 0; a < 65536; a += 256) {
            long d = x * FixedTrig.cos(a) + y * FixedTrig.sin(a);
            if (d > bestDot) { bestDot = d; best = a; }
        }
        int coarse = best;
        for (int a = coarse - 256; a <= coarse + 256; a++) {
            long d = x * FixedTrig.cos(a & 0xFFFF) + y * FixedTrig.sin(a & 0xFFFF);
            if (d > bestDot) { bestDot = d; best = a & 0xFFFF; }
        }
        return best;
    }

    /** Point {@code dist} px along the centreline from the line (negative = before it), {@code off} px to its left. */
    private static int[] pointAt(Track t, long[] len, int seg0, long along0, long dist, long off) {
        int n = t.xs.length, seg = seg0;
        long pos = along0 + dist;
        while (pos < 0) {
            seg = Math.floorMod(seg - 1, n);
            pos += len[seg];
        }
        while (pos > len[seg]) {
            pos -= len[seg];
            seg = (seg + 1) % n;
        }
        long sx = dx(t, seg), sy = dy(t, seg), l = len[seg];
        long x = t.xs[seg] + sx * pos / l - sy * off / l;
        long y = t.ys[seg] + sy * pos / l + sx * off / l;
        return new int[] {(int) x, (int) y};
    }

    private static boolean straightOn(Track t, int i, long dx0, long dy0, long len0, long leni) {
        long dot = dx0 * dx(t, i) + dy0 * dy(t, i);
        return dot * 1000 >= MAX_BEND_COS_MILLI * len0 * leni;
    }

    /** Distance from (px, py) to the nearest road centreline that is not the straight itself. */
    private static long clearance(Track t, int px, int py, int first, int last) {
        int n = t.xs.length;
        long best = Long.MAX_VALUE;
        int span = Math.floorMod(last - first, n);
        for (int i = 0; i < n; i++) {
            int rel = Math.floorMod(i - first, n);
            if (rel <= span + NEIGHBOUR_SEGMENTS || rel >= n - NEIGHBOUR_SEGMENTS) continue;
            int j = (i + 1) % n;
            best = Math.min(best, Track.distSqToSegment(px, py, t.xs[i], t.ys[i], t.xs[j], t.ys[j]));
        }
        return best == Long.MAX_VALUE ? Long.MAX_VALUE : CarCollisions.isqrt(best);
    }

    private static long dx(Track t, int i) { return t.xs[(i + 1) % t.xs.length] - t.xs[i]; }
    private static long dy(Track t, int i) { return t.ys[(i + 1) % t.ys.length] - t.ys[i]; }

    private static long segLen(Track t, int i) {
        long x = dx(t, i), y = dy(t, i);
        return CarCollisions.isqrt(x * x + y * y);
    }

    private static long clamp(long v, long lo, long hi) { return v < lo ? lo : Math.min(v, hi); }
}
