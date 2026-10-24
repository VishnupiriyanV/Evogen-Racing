package evogen.common.game.race;

/**
 * Builds a pit lane for any circuit (E-GAME-4): a lane beside the start/finish straight, offset
 * {@link #OFFSET} px from the centreline, that peels off before the line and rejoins after it, with
 * the pit box in the middle of its full-offset part. It follows the straight only as far as the road
 * stays within {@link #MAX_BEND_DEG} of the line's direction, and goes on the side with more room.
 * Integer-only like the rest of the track code, so every machine builds the same lane.
 */
public final class PitLane {
    private PitLane() {}

    public static final int OFFSET = 46;
    /** The lane must pass inside the finish-line checkpoint, so on tracks with a small one it moves closer. */
    private static final int CHECKPOINT_MARGIN = 4;
    public static final int HALF_WIDTH = 12;
    public static final int BOX_RADIUS = 14;
    /** Stalls in the box, {@link #STALL_SPACING} px apart, so several cars can stop on the same lap. */
    public static final int STALLS = 4, STALL_SPACING = 30;
    static final int MAX_REACH = 400;
    static final int MAX_RAMP = 160;
    static final int STEP = 20;
    /** cos 25° × 1000: segments bending more than this from the line's direction end the straight. */
    private static final int MAX_BEND_COS_MILLI = 906;
    static final int MAX_BEND_DEG = 25;
    /** Segments this close (in index) to the straight are the straight itself, not other road. */
    private static final int NEIGHBOUR_SEGMENTS = 2;

    /** Returns {pitXs, pitYs, stallXs, stallYs}. */
    static int[][] build(Track t) {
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
        back = Math.min(back, MAX_REACH);
        fwd = Math.min(fwd, MAX_REACH);
        long offset = Math.min(OFFSET, t.cpRadius - CHECKPOINT_MARGIN);
        long rampIn = Math.min(MAX_RAMP, back * 2 / 3), rampOut = Math.min(MAX_RAMP, fwd * 2 / 3);

        int count = (int) ((back + fwd) / STEP) + 1;
        long[] at = new long[count];
        for (int k = 0; k < count; k++) at[k] = -back + (long) k * STEP;
        at[count - 1] = fwd;

        int[][] best = null;
        long bestClear = -1;
        for (int side = 1; side >= -1; side -= 2) {
            int[] px = new int[count], py = new int[count];
            long clear = Long.MAX_VALUE;
            for (int k = 0; k < count; k++) {
                long off = offsetAt(at[k], offset, back, fwd, rampIn, rampOut) * side;
                int[] p = pointAt(t, len, seg0, along0, at[k], off);
                px[k] = p[0];
                py[k] = p[1];
                if (off * side == offset) clear = Math.min(clear, clearance(t, px[k], py[k], first, last));
                if (px[k] < HALF_WIDTH || py[k] < HALF_WIDTH || px[k] > t.worldW - HALF_WIDTH || py[k] > t.worldH - HALF_WIDTH) {
                    clear = -1;
                }
            }
            if (clear > bestClear) {
                bestClear = clear;
                long mid = (Math.max(0, -back + rampIn) + fwd - rampOut) / 2;
                int[] sx = new int[STALLS], sy = new int[STALLS];
                for (int k = 0; k < STALLS; k++) {
                    long at0 = mid + (2L * k - (STALLS - 1)) * STALL_SPACING / 2;
                    int[] stall = pointAt(t, len, seg0, along0, at0, offset * side);
                    sx[k] = stall[0];
                    sy[k] = stall[1];
                }
                best = new int[][] {px, py, sx, sy};
            }
        }
        return best;
    }

    private static long offsetAt(long at, long offset, long back, long fwd, long rampIn, long rampOut) {
        long fromStart = at + back, toEnd = fwd - at;
        long off = offset;
        if (rampIn > 0 && fromStart < rampIn) off = Math.min(off, offset * fromStart / rampIn);
        if (rampOut > 0 && toEnd < rampOut) off = Math.min(off, offset * toEnd / rampOut);
        return Math.max(0, off);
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
        return best == Long.MAX_VALUE ? Long.MAX_VALUE : isqrt(best);
    }

    private static long dx(Track t, int i) { return t.xs[(i + 1) % t.xs.length] - t.xs[i]; }
    private static long dy(Track t, int i) { return t.ys[(i + 1) % t.ys.length] - t.ys[i]; }

    private static long segLen(Track t, int i) {
        long x = dx(t, i), y = dy(t, i);
        return isqrt(x * x + y * y);
    }

    private static long clamp(long v, long lo, long hi) { return v < lo ? lo : Math.min(v, hi); }

    static long isqrt(long v) { return CarCollisions.isqrt(v); }
}
