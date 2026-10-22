package evogen.common.game.race;

public final class Tracks {
    private Tracks() {}

    public static final Track NEON_LOOP = grid(neonLoop().withDrsZones(new int[] {0}, new int[] {2}));

    private static Track neonLoop() {
        return new Track(
        // centerline (y-up). Driving direction: index 0 -> 1 -> 2 ... (clockwise on screen)
        new int[]{160, 480, 800, 880, 860, 700, 560, 430, 420, 300, 150,  90, 100},
        new int[]{430, 440, 430, 350, 240, 210, 280, 240, 120,  70, 100, 240, 370},
        34,
        new int[]{320, 860, 420,  90},
        new int[]{435, 240, 120, 240},
        44,
        new int[]{250, 250, 205, 205},
        new int[]{450, 420, 450, 420},
        0,
        3
    );
    }

    public static final Track MONZA = grid(smooth(withRawDrs(new int[] {0, 8}, new int[] {2, 9}, new Track("Monza", 1920, 1080,
        new int[]{300, 840, 1380, 1470, 1580, 1720, 1760, 1700, 1560, 1200, 1080, 940, 600, 320, 190, 200},
        new int[]{880, 890, 880, 800, 840, 760, 560, 400, 320, 300, 210, 300, 270, 280, 480, 720},
        40,
        new int[]{640, 1760, 1080, 190},
        new int[]{886, 560, 215, 480},
        52,
        new int[]{540, 540, 450, 450},
        new int[]{900, 868, 900, 868},
        0, 3))));

    public static final Track MONACO = grid(smooth(withRawDrs(new int[] {0, 11}, new int[] {1, 12}, new Track("Monaco", 1920, 1080,
        new int[]{360, 1120, 1280, 1520, 1720, 1740, 1400, 1310, 1400, 1740, 1760, 1640, 1240, 1120, 1000, 800, 660, 560, 440, 280, 200, 200, 240},
        new int[]{880, 880, 820, 890, 820, 680, 680, 590, 500, 500, 320, 180, 180, 250, 180, 200, 260, 200, 260, 240, 400, 640, 800},
        36,
        new int[]{660, 1310, 1240, 200},
        new int[]{880, 590, 180, 400},
        48,
        new int[]{580, 580, 490, 490},
        new int[]{895, 865, 895, 865},
        0, 2))));

    public static final Track SILVERSTONE = grid(smooth(withRawDrs(new int[] {0, 7}, new int[] {1, 9}, new Track("Silverstone", 1920, 1080,
        new int[]{320, 840, 1120, 1280, 1420, 1540, 1680, 1740, 1720, 1600, 1300, 1120, 840, 600, 360, 220, 180, 240},
        new int[]{840, 900, 840, 900, 800, 880, 780, 600, 320, 180, 220, 320, 280, 200, 240, 400, 600, 760},
        40,
        new int[]{600, 1740, 1300, 180},
        new int[]{872, 600, 220, 600},
        52,
        new int[]{500, 500, 410, 410},
        new int[]{877, 845, 866, 834},
        1200, 3))));

    private static final int SMOOTH_STEP = 40;
    /** Grid slots per track; the first four come from the track data, the rest are generated. */
    public static final int GRID_SLOTS = 16;
    /** Distance between grid rows beyond the second, along the centreline. */
    static final int GRID_ROW_STEP = 40;

    /**
     * Extends the four hand-placed slots to {@link #GRID_SLOTS}: rows 3+ follow slots 2 and 3 back
     * along the centreline (so the back of the grid bends with the track), keeping each side's
     * lateral offset from the centreline. Integer-only, like the rest of the track code.
     */
    static Track grid(Track t) {
        int[] sx = new int[GRID_SLOTS], sy = new int[GRID_SLOTS];
        for (int k = 0; k < GRID_SLOTS; k++) {
            if (k < t.startX.length) {
                sx[k] = t.startX[k];
                sy[k] = t.startY[k];
                continue;
            }
            int side = 2 + k % 2, rowsBack = k / 2 - 1;
            int[] p = backAlong(t, t.startX[side], t.startY[side], rowsBack * GRID_ROW_STEP);
            sx[k] = p[0];
            sy[k] = p[1];
        }
        return t.withStartSlots(sx, sy);
    }

    private static int[] backAlong(Track t, int px, int py, int dist) {
        int n = t.xs.length, seg = t.nearestSegment(px, py);
        long ax = t.xs[seg], ay = t.ys[seg];
        long dx = t.xs[(seg + 1) % n] - ax, dy = t.ys[(seg + 1) % n] - ay;
        long len = Math.max(1, isqrt(dx * dx + dy * dy));
        long along = ((px - ax) * dx + (py - ay) * dy) / len;
        long lateral = (dx * (py - ay) - dy * (px - ax)) / len;
        long remaining = dist;
        while (remaining > along) {
            remaining -= along;
            seg = (seg - 1 + n) % n;
            ax = t.xs[seg];
            ay = t.ys[seg];
            dx = t.xs[(seg + 1) % n] - ax;
            dy = t.ys[(seg + 1) % n] - ay;
            len = Math.max(1, isqrt(dx * dx + dy * dy));
            along = len;
        }
        long at = along - remaining;
        long qx = ax + dx * at / len, qy = ay + dy * at / len;
        return new int[] {(int) (qx - dy * lateral / len), (int) (qy + dx * lateral / len)};
    }

    private static Track withRawDrs(int[] from, int[] to, Track raw) {
        return raw.withDrsZones(from, to);
    }

    static Track smooth(Track raw) {
        int n = raw.xs.length;
        java.util.List<int[]> pts = new java.util.ArrayList<>();
        int[] firstOf = new int[n + 1]; // raw segment -> first smoothed segment
        for (int i = 0; i < n; i++) {
            firstOf[i] = pts.size();
            int i0 = (i - 1 + n) % n, i2 = (i + 1) % n, i3 = (i + 2) % n;
            long dx = raw.xs[i2] - raw.xs[i], dy = raw.ys[i2] - raw.ys[i];
            int steps = (int) Math.max(1, isqrt(dx * dx + dy * dy) / SMOOTH_STEP);
            for (int k = 0; k < steps; k++) {
                pts.add(new int[] {
                        catmull(raw.xs[i0], raw.xs[i], raw.xs[i2], raw.xs[i3], k, steps),
                        catmull(raw.ys[i0], raw.ys[i], raw.ys[i2], raw.ys[i3], k, steps)});
            }
        }
        firstOf[n] = pts.size();
        int[] from = new int[raw.drsFrom.length], to = new int[raw.drsTo.length];
        for (int z = 0; z < from.length; z++) {
            from[z] = firstOf[raw.drsFrom[z]];
            to[z] = firstOf[raw.drsTo[z]];
        }
        int[] xs = new int[pts.size()], ys = new int[pts.size()];
        for (int i = 0; i < xs.length; i++) {
            xs[i] = pts.get(i)[0];
            ys[i] = pts.get(i)[1];
        }
        return new Track(raw.name, raw.worldW, raw.worldH, xs, ys, raw.halfWidth, raw.cpX, raw.cpY, raw.cpRadius,
                raw.startX, raw.startY, raw.startHeading, raw.laps, from, to, true);
    }

    private static int catmull(long p0, long p1, long p2, long p3, long k, long n) {
        long n2 = n * n, n3 = n2 * n;
        long twice = 2 * p1 * n3 + (-p0 + p2) * k * n2 + (2 * p0 - 5 * p1 + 4 * p2 - p3) * k * k * n
                + (-p0 + 3 * p1 - 3 * p2 + p3) * k * k * k;
        return (int) Math.floorDiv(twice + n3, 2 * n3);
    }

    private static long isqrt(long v) {
        long r = 0;
        while ((r + 1) * (r + 1) <= v) r++;
        return r;
    }

    public static final Track[] ALL = {NEON_LOOP, MONZA, MONACO, SILVERSTONE};

    public static Track byId(int id) {
        return id >= 0 && id < ALL.length ? ALL[id] : NEON_LOOP;
    }

    public static int idOf(String name) {
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i].name.equalsIgnoreCase(name) || (i == 0 && name.equalsIgnoreCase("neon"))) return i;
        }
        throw new IllegalArgumentException("unknown track " + name);
    }
}
