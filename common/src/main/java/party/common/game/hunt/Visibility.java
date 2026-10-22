package party.common.game.hunt;

import party.common.math.FixedTrig;

public final class Visibility {
    public static final int HUNTER_RANGE = 260;
    public static final int HIDER_RANGE = 200;
    public static final long COS_HALF_CONE = 53684;

    private Visibility() {}

    public static boolean hunterSees(int vx, int vy, int heading, int tx, int ty, int[][] walls) {
        long dx = tx - vx, dy = ty - vy;
        long d2 = dx * dx + dy * dy;
        if (d2 > (long) HUNTER_RANGE * HUNTER_RANGE) return false;
        if (d2 > 0) {
            long dot = FixedTrig.cos(heading) * dx + FixedTrig.sin(heading) * dy;
            if (dot <= 0) return false;
            // dot / |d| >= cos(35): square both sides, all positive
            if (dot * dot < COS_HALF_CONE * COS_HALF_CONE * d2) return false;
        }
        return clear(vx, vy, tx, ty, walls);
    }

    public static boolean hiderSees(int vx, int vy, int tx, int ty, int[][] walls) {
        long dx = tx - vx, dy = ty - vy;
        return dx * dx + dy * dy <= (long) HIDER_RANGE * HIDER_RANGE && clear(vx, vy, tx, ty, walls);
    }

    public static boolean clear(int ax, int ay, int bx, int by, int[][] walls) {
        for (int[] w : walls) if (segmentHitsRect(ax, ay, bx, by, w[0], w[1], w[0] + w[2], w[1] + w[3])) return false;
        return true;
    }

    static boolean segmentHitsRect(int ax, int ay, int bx, int by, int x0, int y0, int x1, int y1) {
        if (inside(ax, ay, x0, y0, x1, y1) || inside(bx, by, x0, y0, x1, y1)) return true;
        return segmentsCross(ax, ay, bx, by, x0, y0, x1, y0) || segmentsCross(ax, ay, bx, by, x1, y0, x1, y1)
                || segmentsCross(ax, ay, bx, by, x1, y1, x0, y1) || segmentsCross(ax, ay, bx, by, x0, y1, x0, y0);
    }

    private static boolean inside(int x, int y, int x0, int y0, int x1, int y1) {
        return x >= x0 && x <= x1 && y >= y0 && y <= y1;
    }

    private static boolean segmentsCross(int ax, int ay, int bx, int by, int cx, int cy, int dx, int dy) {
        long d1 = orient(cx, cy, dx, dy, ax, ay), d2 = orient(cx, cy, dx, dy, bx, by);
        long d3 = orient(ax, ay, bx, by, cx, cy), d4 = orient(ax, ay, bx, by, dx, dy);
        if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) return true;
        return (d1 == 0 && onSegment(cx, cy, dx, dy, ax, ay)) || (d2 == 0 && onSegment(cx, cy, dx, dy, bx, by))
                || (d3 == 0 && onSegment(ax, ay, bx, by, cx, cy)) || (d4 == 0 && onSegment(ax, ay, bx, by, dx, dy));
    }

    private static long orient(int ax, int ay, int bx, int by, int cx, int cy) {
        return (long) (bx - ax) * (cy - ay) - (long) (by - ay) * (cx - ax);
    }

    private static boolean onSegment(int ax, int ay, int bx, int by, int px, int py) {
        return Math.min(ax, bx) <= px && px <= Math.max(ax, bx) && Math.min(ay, by) <= py && py <= Math.max(ay, by);
    }
}
