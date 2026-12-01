package evogen.client.games.race;

import evogen.common.game.race.Track;

/**
 * Broadcast sector times, worked out in the view from where each car is drawn (the server times laps; sectors are
 * presentation only). The lap is cut into thirds by distance along the centreline; a car's split is timed when it
 * crosses into the next third. Each split is coloured like a broadcast: purple for the session's best, green for the
 * driver's own best, yellow otherwise. A car's first, partial sector after the start is not timed.
 */
final class SectorTimer {
    static final int SECTORS = 3, NONE = 0, YELLOW = 1, GREEN = 2, PURPLE = 3;
    private static final int SEARCH = 6;

    private final Track track;
    private final float[] cum;
    private final float length;
    private final int[] hint, sector;
    private final float[] start;
    private final boolean[] timed;
    /** The current lap's splits of each car (seconds, 0 = not yet) and their colours. */
    final float[][] split;
    final int[][] colour;
    private final float[][] personal;
    private final float[] best = new float[SECTORS];

    SectorTimer(Track track, int cars) {
        this.track = track;
        int n = track.xs.length;
        cum = new float[n + 1];
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            cum[i + 1] = cum[i] + (float) Math.hypot(track.xs[j] - track.xs[i], track.ys[j] - track.ys[i]);
        }
        length = cum[n];
        hint = new int[cars];
        sector = new int[cars];
        start = new float[cars];
        timed = new boolean[cars];
        split = new float[cars][SECTORS];
        colour = new int[cars][SECTORS];
        personal = new float[cars][SECTORS];
        java.util.Arrays.fill(hint, -1);
        java.util.Arrays.fill(sector, -1);
        startLine = along(0, track.cpX[0], track.cpY[0]);
        hint[0] = -1;
    }

    /** Distance along the centreline of the start/finish line: sector 1 starts there. */
    private final float startLine;

    /** Car {@code id} is drawn at sim (x, y) at time {@code now} (seconds). */
    void update(int id, float x, float y, float now) {
        float along = (along(id, x, y) - startLine + length) % length;
        int s = Math.min(SECTORS - 1, (int) (along / length * SECTORS));
        int was = sector[id];
        sector[id] = s;
        if (was < 0) {
            start[id] = now;
            return;
        }
        if (s == was) return;
        if (s != (was + 1) % SECTORS) {   // a jump (reset, wrong way): start again from here
            timed[id] = false;
            start[id] = now;
            return;
        }
        if (s == 0) java.util.Arrays.fill(split[id], 0f);   // a new lap: last lap's splits are cleared
        if (timed[id]) record(id, was, now - start[id]);
        timed[id] = true;
        start[id] = now;
    }

    private void record(int id, int s, float t) {
        split[id][s] = t;
        boolean pb = personal[id][s] == 0 || t < personal[id][s];
        if (pb) personal[id][s] = t;
        boolean overall = best[s] == 0 || t <= best[s];
        if (overall) best[s] = t;
        colour[id][s] = overall ? PURPLE : pb ? GREEN : YELLOW;
    }

    private float along(int id, float x, float y) {
        int n = track.xs.length, from = hint[id], best = 0;
        float bestD = Float.MAX_VALUE, bestT = 0;
        int count = from < 0 ? n : 2 * SEARCH + 1;
        for (int k = 0; k < count; k++) {
            int i = from < 0 ? k : Math.floorMod(from - SEARCH + k, n);
            int j = (i + 1) % n;
            float ex = track.xs[j] - track.xs[i], ey = track.ys[j] - track.ys[i];
            float l2 = ex * ex + ey * ey;
            float t = l2 < 1e-6f ? 0 : Math.max(0, Math.min(1, ((x - track.xs[i]) * ex + (y - track.ys[i]) * ey) / l2));
            float dx = track.xs[i] + ex * t - x, dy = track.ys[i] + ey * t - y;
            float d = dx * dx + dy * dy;
            if (d < bestD) {
                bestD = d;
                best = i;
                bestT = t;
            }
        }
        hint[id] = best;
        return cum[best] + (cum[best + 1] - cum[best]) * bestT;
    }
}
