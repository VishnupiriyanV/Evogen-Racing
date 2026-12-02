package evogen.common.game.race;

public final class Track {
    public final int[] xs, ys;
    public final int halfWidth;
    public final int[] cpX, cpY;
    public final int cpRadius;
    public final int[] startX, startY;
    public final int startHeading;
    public final int laps;
    public final String name;
    public final int worldW, worldH;
    public final int[] drsFrom, drsTo;
    public final boolean gripLimited;
    /** Weather: {@link #DRY} or {@link #WET}; a wet track has less grip and traction ({@link CarSim}). */
    public final int weather;
    public static final int DRY = 0, WET = 1;
    /** Damage rule (optional): hard hits on barriers and cars cost top speed and acceleration ({@link CarSim}). */
    public final boolean damage;
    /**
     * The tyre rule (races with a set length, --length): tyres wear ({@link Tyres}), and the paddock is a pit lane
     * beside the start straight that the cars can drive into for a stop; the grid stays the grid.
     */
    public final boolean tyres;
    /**
     * The qualifying paddock ({@link Paddock}): the middle line of pit lane plus garages (empty on a track without
     * one), the side of the straight it is on (+1 left, -1 right) and the middle of each garage's open front. With a
     * paddock the start slots are inside the garages and {@link #startHeadings} point the cars at the pit lane.
     */
    public final int[] paddockXs, paddockYs, garageXs, garageYs;
    public final int paddockSide;
    /** Heading per start slot (empty: every slot uses {@link #startHeading}). */
    public final int[] startHeadings;
    private static final int[] NONE = new int[0];

    public Track(int[] xs, int[] ys, int halfWidth, int[] cpX, int[] cpY, int cpRadius,
                 int[] startX, int[] startY, int startHeading, int laps) {
        this.xs = xs; this.ys = ys; this.halfWidth = halfWidth;
        this.cpX = cpX; this.cpY = cpY; this.cpRadius = cpRadius;
        this.startX = startX; this.startY = startY; this.startHeading = startHeading;
        this.laps = laps;
        this.name = "Neon Loop";
        this.worldW = 960;
        this.worldH = 540;
        this.drsFrom = new int[0];
        this.drsTo = new int[0];
        this.gripLimited = false;
        this.weather = DRY;
        this.damage = false;
        this.tyres = false;
        this.paddockXs = NONE;
        this.paddockYs = NONE;
        this.paddockSide = 0;
        this.garageXs = NONE;
        this.garageYs = NONE;
        this.startHeadings = NONE;
    }

    public Track(String name, int worldW, int worldH, int[] xs, int[] ys, int halfWidth, int[] cpX, int[] cpY,
                 int cpRadius, int[] startX, int[] startY, int startHeading, int laps) {
        this(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps, new int[0], new int[0]);
    }

    public Track(String name, int worldW, int worldH, int[] xs, int[] ys, int halfWidth, int[] cpX, int[] cpY,
                 int cpRadius, int[] startX, int[] startY, int startHeading, int laps, int[] drsFrom, int[] drsTo) {
        this(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps, drsFrom, drsTo, false);
    }

    public Track(String name, int worldW, int worldH, int[] xs, int[] ys, int halfWidth, int[] cpX, int[] cpY,
                 int cpRadius, int[] startX, int[] startY, int startHeading, int laps, int[] drsFrom, int[] drsTo,
                 boolean gripLimited) {
        this(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps, drsFrom,
                drsTo, gripLimited, DRY, NONE, NONE, 0, NONE, NONE, NONE, false, false);
    }

    private Track(String name, int worldW, int worldH, int[] xs, int[] ys, int halfWidth, int[] cpX, int[] cpY,
                  int cpRadius, int[] startX, int[] startY, int startHeading, int laps, int[] drsFrom, int[] drsTo,
                  boolean gripLimited, int weather, int[] paddockXs, int[] paddockYs, int paddockSide, int[] garageXs,
                  int[] garageYs, int[] startHeadings, boolean damage, boolean tyres) {
        this.weather = weather;
        this.damage = damage;
        this.tyres = tyres;
        this.paddockXs = paddockXs;
        this.paddockYs = paddockYs;
        this.paddockSide = paddockSide;
        this.garageXs = garageXs;
        this.garageYs = garageYs;
        this.startHeadings = startHeadings;
        this.xs = xs; this.ys = ys; this.halfWidth = halfWidth;
        this.cpX = cpX; this.cpY = cpY; this.cpRadius = cpRadius;
        this.startX = startX; this.startY = startY; this.startHeading = startHeading;
        this.laps = laps;
        this.name = name;
        this.worldW = worldW;
        this.worldH = worldH;
        this.drsFrom = drsFrom;
        this.drsTo = drsTo;
        this.gripLimited = gripLimited;
    }

    /**
     * This track enlarged by num/den about the origin (centreline, world, checkpoints, start slots); the road's width,
     * the checkpoint gates and the rules stay. Built before any paddock is added. Integer only.
     */
    public Track scaledBy(long num, long den) {
        int[][] cp = onScaledRoad(cpX, cpY, num, den), start = onScaledRoad(startX, startY, num, den);
        return new Track(name, scale(worldW, num, den), scale(worldH, num, den), scale(xs, num, den), scale(ys, num, den),
                halfWidth, cp[0], cp[1], cpRadius, start[0], start[1], startHeading, laps, drsFrom, drsTo, gripLimited, weather,
                paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, damage, tyres);
    }

    /**
     * Points on or beside the road, moved with it: the foot on the centreline scales, the sideways offset from it does
     * not (the road keeps its width, so a grid slot 15 px off the middle stays 15 px off it).
     */
    private int[][] onScaledRoad(int[] px, int[] py, long num, long den) {
        int[] ox = new int[px.length], oy = new int[py.length];
        int n = xs.length;
        for (int k = 0; k < px.length; k++) {
            int i = nearestSegment(px[k], py[k]), j = (i + 1) % n;
            long ex = xs[j] - xs[i], ey = ys[j] - ys[i], l2 = Math.max(1, ex * ex + ey * ey);
            long u = Math.max(0, Math.min(l2, (px[k] - xs[i]) * ex + (py[k] - ys[i]) * ey));
            long fx = xs[i] + ex * u / l2, fy = ys[i] + ey * u / l2;
            ox[k] = (int) (fx * num / den + (px[k] - fx));
            oy[k] = (int) (fy * num / den + (py[k] - fy));
        }
        return new int[][] {ox, oy};
    }

    /** The whole track enlarged, the road's width, gates and start slots with it (an arcade track: no real size). */
    public Track scaledWhole(long num, long den) {
        return new Track(name, scale(worldW, num, den), scale(worldH, num, den), scale(xs, num, den), scale(ys, num, den),
                scale(halfWidth, num, den), scale(cpX, num, den), scale(cpY, num, den), scale(cpRadius, num, den),
                fromLine(startX, cpX[0], num, den), fromLine(startY, cpY[0], num, den), startHeading, laps, drsFrom, drsTo,
                gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, damage, tyres);
    }

    /** Start slots keep their distance from the start line (the grid behind them must still fit on the straight). */
    private static int[] fromLine(int[] v, int line, long num, long den) {
        int[] out = new int[v.length];
        for (int i = 0; i < v.length; i++) out[i] = scale(line, num, den) + (v[i] - line);
        return out;
    }

    private static int scale(int v, long num, long den) { return (int) (v * num / den); }

    private static int[] scale(int[] v, long num, long den) {
        int[] out = new int[v.length];
        for (int i = 0; i < v.length; i++) out[i] = scale(v[i], num, den);
        return out;
    }

    public Track withStartSlots(int[] sx, int[] sy) {
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, sx, sy, startHeading, laps, drsFrom,
                drsTo, gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, damage, tyres);
    }

    public Track withDrsZones(int[] from, int[] to) {
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps, from,
                to, gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, damage, tyres);
    }

    /** This track in the given weather ({@link #DRY} or {@link #WET}). */
    public Track withWeather(int w) {
        if (w == weather) return this;
        if (w != DRY && w != WET) throw new IllegalArgumentException("weather " + w);
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps,
                drsFrom, drsTo, gripLimited, w, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, damage, tyres);
    }

    public boolean wet() { return weather == WET; }

    /** This race with the tyre rule: wear, and a pit lane (paddock geometry) with the grid kept as the start. */
    public Track withTyres(boolean on) {
        if (on == tyres) return this;
        if (!on) return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading,
                laps, drsFrom, drsTo, gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings,
                damage, false);
        int[][] p = hasPaddock() ? null : Paddock.build(this, startX.length);
        if (p == null) {   // no room for a pit lane (or one already there): wear only
            return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps,
                    drsFrom, drsTo, gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings,
                    damage, true);
        }
        // the paddock's lane and garages, but the cars keep their grid slots and the race's start heading
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps,
                drsFrom, drsTo, gripLimited, weather, p[0], p[1], p[7][0], p[5], p[6], NONE, damage, true);
    }

    /** True when the start slots are the garages (qualifying), not the grid. */
    public boolean startsInGarages() { return startHeadings.length > 0; }

    /** This track with the damage rule on or off. */
    public Track withDamage(boolean on) {
        if (on == damage) return this;
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps,
                drsFrom, drsTo, gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, on, tyres);
    }

    /**
     * This track with the qualifying paddock beside the start straight, its garages as the start slots; the
     * track itself when the straight has no room for them (cars then start on the grid).
     */
    public Track withPaddock() {
        if (hasPaddock()) return this;
        int[][] p = Paddock.build(this, startX.length);
        if (p == null) return this;
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, p[2], p[3], startHeading, laps,
                drsFrom, drsTo, gripLimited, weather, p[0], p[1], p[7][0], p[5], p[6], p[4], damage, tyres);
    }

    public boolean hasPaddock() { return paddockXs.length > 1; }

    /** Heading a car starts with in a slot. */
    public int startHeadingOf(int slot) {
        return slot < startHeadings.length ? startHeadings[slot] : startHeading;
    }

    /** True in the paddock: pit lane or garages (tarmac, and the barrier stands behind the garages instead). */
    public boolean inPaddock(int px, int py) {
        if (!hasPaddock()) return false;
        long hw2 = (long) (Paddock.DEPTH / 2 + 1) * (Paddock.DEPTH / 2 + 1);
        for (int i = 0; i + 1 < paddockXs.length; i++) {
            if (distSqToSegment(px, py, paddockXs[i], paddockYs[i], paddockXs[i + 1], paddockYs[i + 1]) <= hw2) return true;
        }
        return false;
    }

    private volatile long lapPx = -1;

    /** Length of the centreline in px. */
    public long lapPx() {
        long l = lapPx;
        if (l < 0) {
            l = 0;
            for (int i = 0; i < xs.length; i++) {
                long dx = xs[(i + 1) % xs.length] - xs[i], dy = ys[(i + 1) % xs.length] - ys[i];
                l += CarCollisions.isqrt(dx * dx + dy * dy);
            }
            lapPx = l;
        }
        return l;
    }

    /** The race distance in px (laps x lap). */
    public long raceDistancePx() { return lapPx() * laps; }

    /** Per-segment grade in per mille along the lap (uphill positive); empty on a flat track. Built on first use. */
    private volatile int[] grades;   // volatile: bot threads in one JVM share Tracks.byId instances

    /**
     * The real gradient (per mille, uphill positive) of the segment from point i to the next, from the circuit's
     * {@link Elevation} profile at this track's own scale (lap length in px over the real lap in metres). Flat tracks
     * (no profile) give 0. Integer only, so every machine steps the same.
     */
    public int gradeAt(int seg) {
        int[] g = grades;
        if (g == null) {
            g = buildGrades();
            grades = g;
        }
        return g.length == 0 ? 0 : g[seg];
    }

    private int[] buildGrades() {
        Elevation.Profile p = Elevation.of(name);
        if (p == null) return new int[0];
        int n = xs.length;
        long[] len = new long[n];
        long total = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            long dx = xs[j] - xs[i], dy = ys[j] - ys[i];
            len[i] = Math.max(1, CarCollisions.isqrt(dx * dx + dy * dy));
            total += len[i];
        }
        int[] heights = new int[n + 1];   // decimetres x 100 at each point, the last one closes the loop
        long at = 0;
        for (int i = 0; i <= n; i++) {
            heights[i] = heightCentiDm(p, (int) (at * 100_000 / total));
            if (i < n) at += len[i];
        }
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            // grade = rise / run: rise in dm/100, run in m = len px * lapMetres / total px; x 1000 for per mille
            long rise = heights[i + 1] - heights[i];
            long runCentiM = len[i] * p.lapMetres() * 100 / total;   // metres x 100
            out[i] = runCentiM == 0 ? 0 : (int) Math.max(-GRADE_MAX, Math.min(GRADE_MAX, rise * 100 / runCentiM));
        }
        return out;
    }

    /** No grade steeper than this (per mille): the profiles' corners would otherwise give spikes between points. */
    private static final int GRADE_MAX = 250;

    /** Height of the profile in decimetres x 100 at a lap fraction in 1/100000. */
    private static int heightCentiDm(Elevation.Profile p, int frac) {
        int[] pm = p.permille(), dm = p.decimetres();
        long f = frac;   // in 1/100000; profile points are in 1/1000
        for (int k = 0; k + 1 < pm.length; k++) {
            long a = pm[k] * 100L, b = pm[k + 1] * 100L;
            if (f <= b) {
                long u = b == a ? 0 : (f - a) * 1000 / (b - a);
                return (int) (dm[k] * 100L + (dm[k + 1] - dm[k]) * 100L * u / 1000);
            }
        }
        return dm[dm.length - 1] * 100;
    }

    /** Length of the paddock's middle line, from the pit entry to the exit: {total}. */
    public long[] paddockFrame() {
        return new long[] {paddockLength()};
    }

    private volatile long paddockLength = -1;

    /** Length of the paddock's middle line (cached: the sim asks every tick). */
    public long paddockLength() {
        long cached = paddockLength;
        if (cached >= 0) return cached;
        long total = 0;
        for (int i = 0; i + 1 < paddockXs.length; i++) {
            long ex = paddockXs[i + 1] - paddockXs[i], ey = paddockYs[i + 1] - paddockYs[i];
            total += CarCollisions.isqrt(ex * ex + ey * ey);
        }
        paddockLength = total;
        return total;
    }

    /** Distance along the paddock's middle line, from the entry, of its point nearest (px, py). */
    public long paddockAlong(int px, int py) {
        long total = 0, at = 0, best = Long.MAX_VALUE;
        for (int i = 0; i + 1 < paddockXs.length; i++) {
            long ax = paddockXs[i], ay = paddockYs[i], ex = paddockXs[i + 1] - ax, ey = paddockYs[i + 1] - ay;
            long l2 = ex * ex + ey * ey, len = CarCollisions.isqrt(l2);
            long tNum = l2 == 0 ? 0 : Math.max(0, Math.min(l2, (px - ax) * ex + (py - ay) * ey));
            long qx = ax + (l2 == 0 ? 0 : ex * tNum / l2), qy = ay + (l2 == 0 ? 0 : ey * tNum / l2);
            long d2 = (px - qx) * (px - qx) + (py - qy) * (py - qy);
            if (d2 < best) {
                best = d2;
                at = total + (l2 == 0 ? 0 : len * tNum / l2);
            }
            total += len;
        }
        return at;
    }

    /**
     * The point {@code along} the paddock's middle line, moved across so it is {@code out} px from the road's
     * centreline (the middle line is Paddock.DEPTH / 2 past the road edge, on the paddock's side).
     */
    public int[] paddockPoint(long along, long out) {
        return paddockPoint(along, out, new int[2]);
    }

    /** As {@link #paddockPoint(long, long)}, into {@code dst} (no allocation: the sim calls it every tick). */
    public int[] paddockPoint(long along, long out, int[] dst) {
        long walked = 0;
        int last = paddockXs.length - 2;
        for (int i = 0; i <= last; i++) {
            long ax = paddockXs[i], ay = paddockYs[i], ex = paddockXs[i + 1] - ax, ey = paddockYs[i + 1] - ay;
            long len = Math.max(1, CarCollisions.isqrt(ex * ex + ey * ey));
            if (walked + len >= along || i == last) {
                long f = i == last ? Math.max(0, along - walked) : Math.max(0, Math.min(len, along - walked));   // past the exit: on along the last stretch
                long mx = ax + ex * f / len, my = ay + ey * f / len;
                // towards the road: minus the paddock's side times the line's left normal (-ey, ex)
                long shift = (long) halfWidth + Paddock.DEPTH / 2 - out;
                dst[0] = (int) (mx + paddockSide * ey * shift / len);
                dst[1] = (int) (my - paddockSide * ex * shift / len);
                return dst;
            }
            walked += len;
        }
        dst[0] = paddockXs[0];
        dst[1] = paddockYs[0];
        return dst;
    }

    /** Distance (px) from (px, py) to the nearest point of the centreline. */
    private static final ThreadLocal<long[]> FOOT = ThreadLocal.withInitial(() -> new long[2]);

    public long distanceFromCentreline(int px, int py) {
        long[] c = FOOT.get();
        nearestCentrelinePoint(px << 16, py << 16, c);
        long dx = ((long) px << 16) - c[0], dy = ((long) py << 16) - c[1];
        return CarCollisions.isqrt(dx * dx + dy * dy) >> 16;
    }

    /**
     * True along the pit wall: beside the paddock between its end margins (the lane's entry and exit stay open).
     * Measured along the paddock's middle line, at the point nearest (px, py).
     */
    public boolean pitWallSpan(int px, int py) {
        if (!hasPaddock()) return false;
        long total = 0, at = 0, best = Long.MAX_VALUE;
        for (int i = 0; i + 1 < paddockXs.length; i++) {
            long ax = paddockXs[i], ay = paddockYs[i], ex = paddockXs[i + 1] - ax, ey = paddockYs[i + 1] - ay;
            long l2 = ex * ex + ey * ey, len = CarCollisions.isqrt(l2);
            long dot = (px - ax) * ex + (py - ay) * ey;
            long tNum = l2 == 0 ? 0 : Math.max(0, Math.min(l2, dot));
            long qx = ax + (l2 == 0 ? 0 : ex * tNum / l2), qy = ay + (l2 == 0 ? 0 : ey * tNum / l2);
            long d2 = (px - qx) * (px - qx) + (py - qy) * (py - qy);
            if (d2 < best) {
                best = d2;
                at = total + (l2 == 0 ? 0 : len * tNum / l2);
            }
            total += len;
        }
        return at >= Paddock.END_MARGIN && at <= total - Paddock.END_MARGIN;
    }

    /** True on the road. */
    public boolean isOnRoad(int px, int py) {
        long hw2 = (long) halfWidth * halfWidth;
        int n = xs.length;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            if (distSqToSegment(px, py, xs[i], ys[i], xs[j], ys[j]) <= hw2) return true;
        }
        return false;
    }

    /**
     * Barriers stand this far beyond the road edge on both sides of the whole lap (the 3D walls are drawn
     * here and CarSim keeps cars inside them).
     */
    public static final int BARRIER_GAP_PX = 44;

    /** Distance from the centreline to the inner face of the barriers, in px. */
    public int barrierDistance() { return halfWidth + BARRIER_GAP_PX; }

    /**
     * Closest point of the centreline to a Q16.16 position, written to {@code out} as Q16.16 x, y.
     * Integer only, so every machine pushes a car off the barrier to the same spot.
     */
    public void nearestCentrelinePoint(int qx, int qy, long[] out) {
        int n = xs.length;
        long best = Long.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            long ax = (long) xs[i] << 16, ay = (long) ys[i] << 16;
            long dx = xs[j] - xs[i], dy = ys[j] - ys[i];
            long len2 = dx * dx + dy * dy;
            long t = (qx - ax) * dx + (qy - ay) * dy;
            long cx, cy;
            if (len2 == 0 || t <= 0) { cx = ax; cy = ay; }
            else if (t >= len2 << 16) { cx = (long) xs[j] << 16; cy = (long) ys[j] << 16; }
            else { cx = ax + dx * t / len2; cy = ay + dy * t / len2; }
            long ex = (qx - cx) >> 4, ey = (qy - cy) >> 4;
            long d = ex * ex + ey * ey;
            if (d < best) { best = d; out[0] = cx; out[1] = cy; }
        }
    }

    public int nearestSegment(int px, int py) {
        int n = xs.length, best = 0;
        long bestD = Long.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            long d = distSqToSegment(px, py, xs[i], ys[i], xs[j], ys[j]);
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }

    public int drsZoneAt(int px, int py) {
        if (drsFrom.length == 0 || !isOnRoad(px, py)) return -1;
        int seg = nearestSegment(px, py);
        for (int z = 0; z < drsFrom.length; z++) {
            boolean inside = drsFrom[z] <= drsTo[z] ? seg >= drsFrom[z] && seg < drsTo[z] : seg >= drsFrom[z] || seg < drsTo[z];
            if (inside) return z;
        }
        return -1;
    }

    public Track withLaps(int newLaps) {
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, newLaps,
                drsFrom, drsTo, gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, damage, tyres);
    }

    public int checkpointCount() { return cpX.length; }

    /** On the tarmac: the road, or the paddock strip in qualifying. */
    public boolean isOnTrack(int px, int py) {
        return isOnRoad(px, py) || inPaddock(px, py);
    }

    public boolean inCheckpoint(int cp, int px, int py) {
        long dx = px - cpX[cp], dy = py - cpY[cp];
        return dx * dx + dy * dy <= (long) cpRadius * cpRadius;
    }

    public static long distSqToSegment(int px, int py, int ax, int ay, int bx, int by) {
        long dx = bx - ax, dy = by - ay;
        long len2 = dx * dx + dy * dy;
        long t = (long) (px - ax) * dx + (long) (py - ay) * dy;
        long cx, cy;
        if (len2 == 0 || t <= 0) { cx = ax; cy = ay; }
        else if (t >= len2)      { cx = bx; cy = by; }
        else                     { cx = ax + dx * t / len2; cy = ay + dy * t / len2; }
        long ex = px - cx, ey = py - cy;
        return ex * ex + ey * ey;
    }
}
