package party.common.game.race;

/**
 * Immutable track definition in integer world pixels, y-UP (libGDX convention), world 960 x 540.
 * The centerline is a CLOSED polyline. A point is on the track if its distance to the nearest
 * centerline segment is <= halfWidth. Checkpoint 0 is the start/finish zone.
 * Integer-only (long arithmetic), therefore deterministic on every JVM.
 */
public final class Track {
    public final int[] xs, ys;          // centerline points, px
    public final int halfWidth;         // px
    public final int[] cpX, cpY;        // checkpoint zone centres, px; index 0 = finish line
    public final int cpRadius;          // px
    public final int[] startX, startY;  // grid slots for players 0..3, px
    public final int startHeading;      // binary angle (0 = east)
    public final int laps;
    public final String name;
    public final int worldW, worldH;      // px; cars are kept 8 px inside

    public Track(int[] xs, int[] ys, int halfWidth, int[] cpX, int[] cpY, int cpRadius,
                 int[] startX, int[] startY, int startHeading, int laps) {
        this.xs = xs; this.ys = ys; this.halfWidth = halfWidth;
        this.cpX = cpX; this.cpY = cpY; this.cpRadius = cpRadius;
        this.startX = startX; this.startY = startY; this.startHeading = startHeading;
        this.laps = laps;
        this.name = "Neon Loop";
        this.worldW = 960;
        this.worldH = 540;
    }

    public Track(String name, int worldW, int worldH, int[] xs, int[] ys, int halfWidth, int[] cpX, int[] cpY,
                 int cpRadius, int[] startX, int[] startY, int startHeading, int laps) {
        this.xs = xs; this.ys = ys; this.halfWidth = halfWidth;
        this.cpX = cpX; this.cpY = cpY; this.cpRadius = cpRadius;
        this.startX = startX; this.startY = startY; this.startHeading = startHeading;
        this.laps = laps;
        this.name = name;
        this.worldW = worldW;
        this.worldH = worldH;
    }

    /** Same track, different number of laps (--laps). */
    public Track withLaps(int newLaps) {
        return new Track(name, worldW, worldH, xs, ys, halfWidth, cpX, cpY, cpRadius, startX, startY, startHeading, newLaps);
    }

    public int checkpointCount() { return cpX.length; }

    public boolean isOnTrack(int px, int py) {
        long hw2 = (long) halfWidth * halfWidth;
        int n = xs.length;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            if (distSqToSegment(px, py, xs[i], ys[i], xs[j], ys[j]) <= hw2) return true;
        }
        return false;
    }

    public boolean inCheckpoint(int cp, int px, int py) {
        long dx = px - cpX[cp], dy = py - cpY[cp];
        return dx * dx + dy * dy <= (long) cpRadius * cpRadius;
    }

    /** Squared distance from P to segment AB, all integer px. Integer division truncates (deterministic). */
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
