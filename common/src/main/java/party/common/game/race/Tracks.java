package party.common.game.race;

/**
 * Shipped tracks. NEON_LOOP is the verified reference track (960x540, one screen). The others are
 * F1-inspired layouts in a 1920x1080 world that the camera follows; TracksTest checks their geometry
 * and that the autopilot can finish them.
 */
public final class Tracks {
    private Tracks() {}

    public static final Track NEON_LOOP = neonLoop().withDrsZones(new int[] {0}, new int[] {2});

    private static Track neonLoop() {
        return new Track(
        // centerline (y-up). Driving direction: index 0 -> 1 -> 2 ... (clockwise on screen)
        new int[]{160, 480, 800, 880, 860, 700, 560, 430, 420, 300, 150,  90, 100},
        new int[]{430, 440, 430, 350, 240, 210, 280, 240, 120,  70, 100, 240, 370},
        34,                                   // half width px (track is 68 px wide)
        new int[]{320, 860, 420,  90},        // checkpoints: 0 = finish, then 1, 2, 3 in order
        new int[]{435, 240, 120, 240},
        44,                                   // checkpoint radius px (covers full track width)
        new int[]{250, 250, 205, 205},        // start grid: P0 front-top, P1 front-bottom, P2/P3 second row
        new int[]{450, 420, 450, 420},
        0,                                    // heading east
        3                                     // laps
    );
    }

    /** Monza: long straights broken by chicanes, Lesmo, Ascari and the Parabolica. */
    public static final Track MONZA = smooth(withRawDrs(new int[] {0, 8}, new int[] {2, 9}, new Track("Monza", 1920, 1080,
        new int[]{300, 840, 1380, 1470, 1580, 1720, 1760, 1700, 1560, 1200, 1080, 940, 600, 320, 190, 200},
        new int[]{880, 890, 880, 800, 840, 760, 560, 400, 320, 300, 210, 300, 270, 280, 480, 720},
        40,
        new int[]{640, 1760, 1080, 190},
        new int[]{886, 560, 215, 480},
        52,
        new int[]{540, 540, 450, 450},
        new int[]{900, 868, 900, 868},
        0, 3)));

    /** Monaco: narrow, Ste Devote, Casino, the Loews hairpin, the tunnel run and the pool chicanes. */
    public static final Track MONACO = smooth(withRawDrs(new int[] {0, 11}, new int[] {1, 12}, new Track("Monaco", 1920, 1080,
        new int[]{360, 1120, 1280, 1520, 1720, 1740, 1400, 1310, 1400, 1740, 1760, 1640, 1240, 1120, 1000, 800, 660, 560, 440, 280, 200, 200, 240},
        new int[]{880, 880, 820, 890, 820, 680, 680, 590, 500, 500, 320, 180, 180, 250, 180, 200, 260, 200, 260, 240, 400, 640, 800},
        36,
        new int[]{660, 1310, 1240, 200},
        new int[]{880, 590, 180, 400},
        48,
        new int[]{580, 580, 490, 490},
        new int[]{895, 865, 895, 865},
        0, 2)));   // tight street circuit: two laps keep it under a minute and a half

    /** Silverstone: fast and flowing, Copse, Maggotts-Becketts, the Hangar straight, Stowe and Club. */
    public static final Track SILVERSTONE = smooth(withRawDrs(new int[] {0, 7}, new int[] {1, 9}, new Track("Silverstone", 1920, 1080,
        new int[]{320, 840, 1120, 1280, 1420, 1540, 1680, 1740, 1720, 1600, 1300, 1120, 840, 600, 360, 220, 180, 240},
        new int[]{840, 900, 840, 900, 800, 880, 780, 600, 320, 180, 220, 320, 280, 200, 240, 400, 600, 760},
        40,
        new int[]{600, 1740, 1300, 180},
        new int[]{872, 600, 220, 600},
        52,
        new int[]{500, 500, 410, 410},
        new int[]{877, 845, 866, 834},
        1200, 3)));

    /** Spacing of the smoothed centreline, px. */
    private static final int SMOOTH_STEP = 40;

    /**
     * Catmull-Rom through the hand-placed corner points, so the circuits flow instead of having
     * hard corners. Integer-only (every point is a rational of the control points), so it is
     * deterministic like the rest of the simulation. The curve passes through every control point.
     */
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

    /** One coordinate of the Catmull-Rom point at t = k / n between p1 and p2, rounded. */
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

    /** By id: the id is what goes on the wire in the TRACK event. */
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
