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
    /** Tyre wear and pit stops are on (E-GAME-4); only then does the track have a pit lane. */
    public final boolean tyres;
    /** Pit lane centreline (empty without tyres), its half-width, and the pit stalls (the box). */
    public final int[] pitXs, pitYs;
    public final int pitHalfWidth;
    /** Stall centres along the lane ({@link PitLane#STALLS} of them); stall 0 is also pitBoxX/Y. */
    public final int[] pitStallX, pitStallY;
    public final int pitBoxX, pitBoxY;
    /** Weather (E-GAME-5): {@link #DRY} or {@link #WET}; a wet track has less grip and traction ({@link CarSim}). */
    public final int weather;
    public static final int DRY = 0, WET = 1;
    /** Kart mode (E-GAME-7): ACTION uses the item in hand instead of opening DRS; see {@link KartItems}. */
    public final boolean kart;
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
        this.tyres = false;
        this.pitXs = NONE;
        this.pitYs = NONE;
        this.pitHalfWidth = 0;
        this.pitStallX = NONE;
        this.pitStallY = NONE;
        this.pitBoxX = 0;
        this.pitBoxY = 0;
        this.weather = DRY;
        this.kart = false;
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
                drsTo, gripLimited, false, NONE, NONE, 0, NONE, NONE, DRY, false);
    }

    private Track(String name, int worldW, int worldH, int[] xs, int[] ys, int halfWidth, int[] cpX, int[] cpY,
                  int cpRadius, int[] startX, int[] startY, int startHeading, int laps, int[] drsFrom, int[] drsTo,
                  boolean gripLimited, boolean tyres, int[] pitXs, int[] pitYs, int pitHalfWidth, int[] pitStallX,
                  int[] pitStallY, int weather, boolean kart) {
        this.weather = weather;
        this.kart = kart;
        this.tyres = tyres;
        this.pitXs = pitXs;
        this.pitYs = pitYs;
        this.pitHalfWidth = pitHalfWidth;
        this.pitStallX = pitStallX;
        this.pitStallY = pitStallY;
        this.pitBoxX = pitStallX.length > 0 ? pitStallX[0] : 0;
        this.pitBoxY = pitStallY.length > 0 ? pitStallY[0] : 0;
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
                drsTo, gripLimited, tyres, pitXs, pitYs, pitHalfWidth, pitStallX, pitStallY, weather, kart);
    }

    public Track withDrsZones(int[] from, int[] to) {
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps, from,
                to, gripLimited, tyres, pitXs, pitYs, pitHalfWidth, pitStallX, pitStallY, weather, kart);
    }

    /** This track with tyre wear on and a pit lane alongside the start/finish straight ({@link PitLane}). */
    public Track withTyres() {
        if (tyres) return this;
        int[][] pit = PitLane.build(this);
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps,
                drsFrom, drsTo, gripLimited, true, pit[0], pit[1], PitLane.HALF_WIDTH, pit[2], pit[3], weather, kart);
    }

    /** This track in the given weather ({@link #DRY} or {@link #WET}). */
    public Track withWeather(int w) {
        if (w == weather) return this;
        if (w != DRY && w != WET) throw new IllegalArgumentException("weather " + w);
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps,
                drsFrom, drsTo, gripLimited, tyres, pitXs, pitYs, pitHalfWidth, pitStallX, pitStallY, w, kart);
    }

    public boolean wet() { return weather == WET; }

    /** This track with kart rules (item boxes, ACTION = use item). */
    public Track withKart() {
        if (kart) return this;
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, laps,
                drsFrom, drsTo, gripLimited, tyres, pitXs, pitYs, pitHalfWidth, pitStallX, pitStallY, weather, true);
    }

    /** True on the main road (the pit lane does not count). */
    public boolean isOnRoad(int px, int py) {
        long hw2 = (long) halfWidth * halfWidth;
        int n = xs.length;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            if (distSqToSegment(px, py, xs[i], ys[i], xs[j], ys[j]) <= hw2) return true;
        }
        return false;
    }

    /** True in the pit lane and off the main road (where the pit speed limit applies). */
    public boolean inPitLane(int px, int py) {
        return pitXs.length > 1 && onPitPolyline(px, py) && !isOnRoad(px, py);
    }

    private boolean onPitPolyline(int px, int py) {
        long hw2 = (long) pitHalfWidth * pitHalfWidth;
        for (int i = 0; i + 1 < pitXs.length; i++) {
            if (distSqToSegment(px, py, pitXs[i], pitYs[i], pitXs[i + 1], pitYs[i + 1]) <= hw2) return true;
        }
        return false;
    }

    /** True when the point is inside a pit stall (where a stationary car gets new tyres). */
    public boolean inPitBox(int px, int py) {
        for (int k = 0; k < pitStallX.length; k++) {
            long dx = px - pitStallX[k], dy = py - pitStallY[k];
            if (dx * dx + dy * dy <= (long) PitLane.BOX_RADIUS * PitLane.BOX_RADIUS) return true;
        }
        return false;
    }

    /**
     * Barriers stand this far beyond the road edge on both sides of the whole lap (the 3D walls are drawn
     * here and CarSim keeps cars inside them). The pit lane is the only way past.
     */
    public static final int BARRIER_GAP_PX = 44;

    /** Distance from the centreline to the inner face of the barriers, in px. */
    public int barrierDistance() { return halfWidth + BARRIER_GAP_PX; }

    /** True in the pit lane polyline (cars there are not held by the barriers). */
    public boolean inPitArea(int px, int py) {
        return pitXs.length > 1 && onPitPolyline(px, py);
    }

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
                drsFrom, drsTo, gripLimited, tyres, pitXs, pitYs, pitHalfWidth, pitStallX, pitStallY, weather, kart);
    }

    public int checkpointCount() { return cpX.length; }

    /** On the road or in the pit lane (both are tarmac). */
    public boolean isOnTrack(int px, int py) {
        return isOnRoad(px, py) || (pitXs.length > 1 && onPitPolyline(px, py));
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
