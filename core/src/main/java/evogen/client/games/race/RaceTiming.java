package evogen.client.games.race;

import evogen.common.game.GameConstants;
import evogen.common.game.race.Track;

final class RaceTiming {
    static final float GAP_SPEED_PX_S = 180f;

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

    private float arcRaw(float x, float y) {
        float a = arcAlong(x, y) - finishArc;
        return a < 0 ? a + lapLength : a;
    }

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

    void start(float now) {
        if (started) return;
        started = true;
        for (int id : seats) lapStart[id] = now;
    }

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

    int place(int id) {
        for (int i = 0; i < order.length; i++) if (order[i] == id) return i + 1;
        return 0;
    }

    float gapPx(int id) {
        return Math.max(0, progress[order[0]] - progress[id]);
    }

    int leaderLap() {
        return order.length == 0 ? 1 : Math.min(track.laps, lap[order[0]] + 1);
    }
}
