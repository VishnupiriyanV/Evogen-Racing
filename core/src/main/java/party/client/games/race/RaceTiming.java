package party.client.games.race;

import party.common.game.GameConstants;
import party.common.game.race.Track;

/**
 * The broadcast's timing feed, worked out on the client from what it already draws: distance along
 * the centreline for gaps, running order, lap changes (lap banners, fastest lap) and finishes.
 * Render-side only; the server's placements are what score the race.
 */
final class RaceTiming {
    /** Gaps are shown in seconds at full racing speed (CarSim.MAX_SPEED = 180 px/s). */
    static final float GAP_SPEED_PX_S = 180f;

    /** Things the broadcast announces in its lower third. */
    interface Listener {
        void leaderLap(int lap, boolean finalLap);
        void fastestLap(int id, float seconds);
        void finished(int id, int position);
    }

    private final Track track;
    private final int[] seats;
    private final float[] segStart;
    private final float lapLength, finishArc, cp1Arc;
    private final int max = GameConstants.MAX_PLAYERS;
    private final float[] progress = new float[max];
    private final int[] lap = new int[max];
    private final boolean[] finished = new boolean[max], known = new boolean[max];
    private final float[] lapStart = new float[max];
    private final int[] finishPos = new int[max];
    private int finishers;
    /** Seat ids in running order (finished cars first, in finishing order). */
    final int[] order;
    private int leaderLapShown = 1;
    private float bestLap = Float.MAX_VALUE;
    private boolean started;

    RaceTiming(Track track, int[] seats) {
        this.track = track;
        this.seats = seats.clone();
        this.order = seats.clone();
        int n = track.xs.length;
        segStart = new float[n + 1];
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            segStart[i + 1] = segStart[i] + (float) Math.hypot(track.xs[j] - track.xs[i], track.ys[j] - track.ys[i]);
        }
        lapLength = segStart[n];
        finishArc = arcAlong(track.cpX[0], track.cpY[0]);
        cp1Arc = track.checkpointCount() > 1 ? arcRaw(track.cpX[1], track.cpY[1]) : lapLength / 2;
    }

    float lapLength() { return lapLength; }

    /** Distance along the centreline from the finish line, 0..lapLength. */
    private float arcRaw(float x, float y) {
        float a = arcAlong(x, y) - finishArc;
        return a < 0 ? a + lapLength : a;
    }

    /** Distance along the centreline from its first point to the projection of (x, y). */
    private float arcAlong(float x, float y) {
        int n = track.xs.length, best = 0;
        float bestD = Float.MAX_VALUE, bestT = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float ax = track.xs[i], ay = track.ys[i], dx = track.xs[j] - ax, dy = track.ys[j] - ay;
            float len2 = dx * dx + dy * dy;
            float t = len2 == 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / len2));
            float ex = ax + dx * t - x, ey = ay + dy * t - y, d = ex * ex + ey * ey;
            if (d < bestD) {
                bestD = d;
                best = i;
                bestT = t;
            }
        }
        return segStart[best] + (segStart[best + 1] - segStart[best]) * bestT;
    }

    /** Called when the lights go out: every car starts its first lap now. */
    void start(float now) {
        if (started) return;
        started = true;
        for (int id : seats) lapStart[id] = now;
    }

    /**
     * One car's latest state. A car sitting just behind the line with nextCp == 1 has not yet
     * started this lap (the grid is behind the line), so its distance counts as negative.
     */
    void update(int id, float x, float y, int laps, int nextCp, boolean fin, float now, Listener l) {
        float a = arcRaw(x, y);
        if (nextCp == 1 && a > (cp1Arc + lapLength) / 2) a -= lapLength;
        progress[id] = laps * lapLength + a;
        if (known[id] && laps > lap[id] && started && laps <= track.laps) {
            float t = now - lapStart[id];
            lapStart[id] = now;
            if (t > 0 && t < bestLap) {
                bestLap = t;
                l.fastestLap(id, t);
            }
        }
        lap[id] = laps;
        if (fin && !finished[id]) {
            finishPos[id] = ++finishers;
            l.finished(id, finishers);
        }
        finished[id] = fin;
        known[id] = true;
    }

    /** Re-sorts the running order and announces the leader starting a new lap. */
    void sort(Listener l) {
        for (int i = 1; i < order.length; i++) {
            int v = order[i], j = i - 1;
            while (j >= 0 && ahead(v, order[j])) {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = v;
        }
        if (order.length == 0 || !started) return;
        int leaderLap = Math.min(track.laps, lap[order[0]] + 1);
        if (leaderLap > leaderLapShown && !finished[order[0]]) {
            leaderLapShown = leaderLap;
            l.leaderLap(leaderLap, leaderLap == track.laps && track.laps > 1);
        }
    }

    private boolean ahead(int a, int b) {
        if (finished[a] != finished[b]) return finished[a];
        if (finished[a]) return finishPos[a] < finishPos[b];
        return progress[a] > progress[b];
    }

    boolean finished(int id) { return finished[id]; }

    boolean known(int id) { return known[id]; }

    int lapOf(int id) { return lap[id]; }

    /** 1-based place of a car in the running order, 0 if unknown. */
    int place(int id) {
        for (int i = 0; i < order.length; i++) if (order[i] == id) return i + 1;
        return 0;
    }

    /** Gap to the car in front of everyone, in px along the centreline. */
    float gapPx(int id) {
        return Math.max(0, progress[order[0]] - progress[id]);
    }

    /** The lap the leader is on, 1-based, capped at the race length. */
    int leaderLap() {
        return order.length == 0 ? 1 : Math.min(track.laps, lap[order[0]] + 1);
    }
}
