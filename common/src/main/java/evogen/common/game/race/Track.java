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
                drsTo, gripLimited, DRY, NONE, NONE, 0, NONE, NONE, NONE, false);
    }

    private Track(String name, int worldW, int worldH, int[] xs, int[] ys, int halfWidth, int[] cpX, int[] cpY,
                  int cpRadius, int[] startX, int[] startY, int startHeading, int laps, int[] drsFrom, int[] drsTo,
                  boolean gripLimited, int weather, int[] paddockXs, int[] paddockYs, int paddockSide, int[] garageXs,
                  int[] garageYs, int[] startHeadings, boolean damage) {
        this.weather = weather;
        this.damage = damage;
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

    public Track withStartSlots(int[] sx, int[] sy) {
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, sx, sy, startHeading, laps, drsFrom,
                drsTo, gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, damage);
    }

    public Track withDrsZones(int[] from, int[] to) {
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps, from,
                to, gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, damage);
    }

    /** This track in the given weather ({@link #DRY} or {@link #WET}). */
    public Track withWeather(int w) {
        if (w == weather) return this;
        if (w != DRY && w != WET) throw new IllegalArgumentException("weather " + w);
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps,
                drsFrom, drsTo, gripLimited, w, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, damage);
    }

    public boolean wet() { return weather == WET; }

    /** This track with the damage rule on or off. */
    public Track withDamage(boolean on) {
        if (on == damage) return this;
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps,
                drsFrom, drsTo, gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, on);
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
                drsFrom, drsTo, gripLimited, weather, p[0], p[1], p[7][0], p[5], p[6], p[4], damage);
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
                drsFrom, drsTo, gripLimited, weather, paddockXs, paddockYs, paddockSide, garageXs, garageYs, startHeadings, damage);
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
