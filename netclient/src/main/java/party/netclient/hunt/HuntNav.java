package party.netclient.hunt;

import java.util.Arrays;
import party.common.game.hunt.HuntMap;
import party.common.game.hunt.HuntSim;
import party.common.game.hunt.HuntState;
import party.common.game.hunt.Visibility;
import party.common.game.race.Buttons;

/**
 * Navigation on the Shadow Hunt map for bots: a 20 px grid of cells a player fits in, breadth-first
 * distances from a cell, the next waypoint toward a goal, and W/A/S/D buttons that steer toward a
 * point. Built once (the map is static).
 */
public final class HuntNav {
    public static final int CELL = 20;
    public static final int COLS = HuntMap.WIDTH / CELL, ROWS = HuntMap.HEIGHT / CELL;
    private static final int UNREACHABLE = Integer.MAX_VALUE;
    private static final int LOOK_AHEAD = 3;
    private static final int ARRIVE_PX = 3;
    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1}, DY = {0, 0, 1, -1, 1, -1, 1, -1};

    private final boolean[] free = new boolean[COLS * ROWS];
    private final int[] dist = new int[COLS * ROWS];
    private final int[] queue = new int[COLS * ROWS];
    private int distFrom = -1;

    public HuntNav() {
        HuntState probe = new HuntState();
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                // a little margin so paths do not graze wall corners
                boolean ok = true;
                for (int oy = -2; oy <= 2 && ok; oy += 4) {
                    for (int ox = -2; ox <= 2 && ok; ox += 4) {
                        probe.set(centerX(c) + ox, centerY(r) + oy, 0);
                        ok = !HuntSim.insideWall(probe) && probe.px() >= HuntSim.RADIUS && probe.py() >= HuntSim.RADIUS
                                && probe.px() <= HuntMap.WIDTH - HuntSim.RADIUS && probe.py() <= HuntMap.HEIGHT - HuntSim.RADIUS;
                    }
                }
                free[r * COLS + c] = ok;
            }
        }
    }

    public static int centerX(int col) { return col * CELL + CELL / 2; }
    public static int centerY(int row) { return row * CELL + CELL / 2; }
    public static int cellOf(int px, int py) {
        int c = Math.max(0, Math.min(COLS - 1, px / CELL)), r = Math.max(0, Math.min(ROWS - 1, py / CELL));
        return r * COLS + c;
    }
    public static int cx(int cell) { return centerX(cell % COLS); }
    public static int cy(int cell) { return centerY(cell / COLS); }

    public boolean isFree(int cell) { return cell >= 0 && cell < free.length && free[cell]; }

    /** The free cell nearest to a point (players hugging a wall sit in a blocked cell). */
    public int nearestFree(int px, int py) {
        int start = cellOf(px, py);
        if (free[start]) return start;
        int best = -1;
        long bestD = Long.MAX_VALUE;
        for (int i = 0; i < free.length; i++) {
            if (!free[i]) continue;
            long dx = cx(i) - px, dy = cy(i) - py, d = dx * dx + dy * dy;
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }

    /** Breadth-first step counts from a point to every free cell (8-connected, no corner cutting). */
    public void computeFrom(int px, int py) {
        distFrom = nearestFree(px, py);
        fill(distFrom, dist);
    }

    /** Like computeFrom, into a caller's array (cellCount() long); unreachable cells get -1. */
    public void distancesFrom(int px, int py, int[] out) {
        fill(nearestFree(px, py), out);
        for (int i = 0; i < out.length; i++) if (out[i] == UNREACHABLE) out[i] = -1;
    }

    private void fill(int start, int[] dist) {
        Arrays.fill(dist, UNREACHABLE);
        if (start < 0) return;
        int head = 0, tail = 0;
        dist[start] = 0;
        queue[tail++] = start;
        while (head < tail) {
            int cur = queue[head++];
            int c = cur % COLS, r = cur / COLS;
            for (int k = 0; k < DX.length; k++) {
                int nc = c + DX[k], nr = r + DY[k];
                if (nc < 0 || nr < 0 || nc >= COLS || nr >= ROWS) continue;
                int n = nr * COLS + nc;
                if (!free[n] || dist[n] != UNREACHABLE) continue;
                if (k >= 4 && (!free[r * COLS + nc] || !free[nr * COLS + c])) continue;
                dist[n] = dist[cur] + 1;
                queue[tail++] = n;
            }
        }
    }

    /** Steps from the last computeFrom origin, or -1 if unreachable. */
    public int distanceTo(int cell) {
        return cell >= 0 && dist[cell] != UNREACHABLE ? dist[cell] : -1;
    }

    /**
     * The waypoint (cell) a few steps along the shortest path from me toward goal. Uses distances
     * computed FROM the goal (computeFrom(goal)), walking downhill from my cell.
     */
    public int nextWaypoint(int myX, int myY) {
        int cur = nearestFree(myX, myY);
        if (cur < 0 || dist[cur] == UNREACHABLE) return -1;
        for (int step = 0; step < LOOK_AHEAD && dist[cur] > 0; step++) {
            int c = cur % COLS, r = cur / COLS, best = cur;
            for (int k = 0; k < DX.length; k++) {
                int nc = c + DX[k], nr = r + DY[k];
                if (nc < 0 || nr < 0 || nc >= COLS || nr >= ROWS) continue;
                int n = nr * COLS + nc;
                if (!free[n] || dist[n] == UNREACHABLE) continue;
                if (k >= 4 && (!free[r * COLS + nc] || !free[nr * COLS + c])) continue;
                if (dist[n] < dist[best]) best = n;
            }
            if (best == cur) break;
            cur = best;
        }
        return cur;
    }

    public int origin() { return distFrom; }

    /** W/A/S/D buttons that move from (x, y) toward (tx, ty) in the nearest of 8 directions. */
    public static int steer(float x, float y, float tx, float ty) {
        float dx = tx - x, dy = ty - y;
        if (Math.abs(dx) < ARRIVE_PX && Math.abs(dy) < ARRIVE_PX) return 0;
        double a = Math.atan2(dy, dx);
        int sector = (int) Math.round(a / (Math.PI / 4));
        int sx = (int) Math.round(Math.cos(sector * Math.PI / 4)), sy = (int) Math.round(Math.sin(sector * Math.PI / 4));
        int b = 0;
        if (sx > 0) b |= Buttons.RIGHT;
        if (sx < 0) b |= Buttons.LEFT;
        if (sy > 0) b |= Buttons.THROTTLE;
        if (sy < 0) b |= Buttons.BRAKE;
        return b;
    }

    /** True if a cell centre is out of the hunter's sight from (hx, hy): beyond its range or behind a wall. */
    public static boolean hiddenFrom(int cell, int hx, int hy) {
        long dx = cx(cell) - hx, dy = cy(cell) - hy;
        long r = Visibility.HUNTER_RANGE + 20;
        return dx * dx + dy * dy > r * r || !Visibility.clear(hx, hy, cx(cell), cy(cell), HuntMap.WALLS);
    }

    public int cellCount() { return free.length; }
}
