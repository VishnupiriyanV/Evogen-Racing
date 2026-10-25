package evogen.common.game.race;

import evogen.common.math.FixedTrig;

public final class CarCollisions {
    /** Grid slots and pit stalls keep at least 2 x this between car centres. */
    public static final int RADIUS = 11;
    /**
     * A car's body is three circles of CIRCLE_R along its heading, CIRCLE_SPACING apart: a 30 x 12 px
     * footprint like the 3D model (28 x 12), so cars touch nose to tail and side by side where they look it.
     */
    public static final int CIRCLE_R = 6, CIRCLE_SPACING = 9;
    private static final int CIRCLES = 3;
    /** Extra push per car, 1/16 px (Q16.16). */
    private static final long PUSH_MARGIN = 1 << 12;
    private static final long MIN_DIST = (2L * CIRCLE_R) << 16;
    // a contact usually lasts a few ticks, so the per-tick loss must be small: 1/16
    private static final int SPEED_KEEP_NUM = 15, SPEED_KEEP_DEN = 16;

    private CarCollisions() {}

    public static int resolve(CarState[] cars, Track t) {
        int touched = 0;
        long[] ca = new long[2 * CIRCLES], cb = new long[2 * CIRCLES], push = new long[3];
        for (int i = 0; i < cars.length; i++) {
            for (int j = i + 1; j < cars.length; j++) {
                CarState a = cars[i], b = cars[j];
                if (a == null || b == null) continue;
                // the pit lane is single file past the stalls: cars in it are ghosts (E-GAME-4)
                if (t.pitXs.length > 0 && (t.inPitLane(a.x >> 16, a.y >> 16) || t.inPitLane(b.x >> 16, b.y >> 16))) continue;
                circles(a, ca);
                circles(b, cb);
                if (!deepest(ca, cb, push)) continue;
                long half = push[2] / 2 + PUSH_MARGIN;   // rounding must not leave them touching
                int px = (int) ((push[0] * half) >> 16), py = (int) ((push[1] * half) >> 16);
                a.x -= px;
                a.y -= py;
                b.x += px;
                b.y += py;
                a.speed = a.speed * SPEED_KEEP_NUM / SPEED_KEEP_DEN;
                b.speed = b.speed * SPEED_KEEP_NUM / SPEED_KEEP_DEN;
                clamp(a, t);
                clamp(b, t);
                touched |= (1 << i) | (1 << j);
            }
        }
        return touched;
    }

    /** True when the two car bodies overlap. */
    public static boolean overlap(CarState a, CarState b) {
        long[] ca = new long[2 * CIRCLES], cb = new long[2 * CIRCLES];
        circles(a, ca);
        circles(b, cb);
        return deepest(ca, cb, new long[3]);
    }

    /** Circle centres (Q16.16) of a car's body, rear to front. */
    private static void circles(CarState s, long[] out) {
        long ox = (long) FixedTrig.cos(s.heading) * CIRCLE_SPACING, oy = (long) FixedTrig.sin(s.heading) * CIRCLE_SPACING;
        for (int k = 0; k < CIRCLES; k++) {
            int m = k - CIRCLES / 2;
            out[2 * k] = s.x + ox * m;
            out[2 * k + 1] = s.y + oy * m;
        }
    }

    /**
     * The most overlapping circle pair of two bodies: unit normal from a to b (Q16.16) in out[0..1] and
     * the overlap depth (Q16.16 px) in out[2]. False when they do not touch.
     */
    private static boolean deepest(long[] ca, long[] cb, long[] out) {
        long bestD = Long.MAX_VALUE, bdx = 0, bdy = 0;
        for (int p = 0; p < CIRCLES; p++) {
            for (int q = 0; q < CIRCLES; q++) {
                long dx = cb[2 * q] - ca[2 * p], dy = cb[2 * q + 1] - ca[2 * p + 1];
                long d2 = dx * dx + dy * dy;
                if (d2 < bestD) { bestD = d2; bdx = dx; bdy = dy; }
            }
        }
        if (bestD >= MIN_DIST * MIN_DIST) return false;
        long d = isqrt(bestD);
        if (d == 0) {
            out[0] = 1 << 16;
            out[1] = 0;
        } else {
            out[0] = (bdx << 16) / d;
            out[1] = (bdy << 16) / d;
        }
        out[2] = MIN_DIST - d;
        return true;
    }

    private static void clamp(CarState s, Track t) {
        s.x = Math.max(CarSim.MIN_X, Math.min((t.worldW - 8) << 16, s.x));
        s.y = Math.max(CarSim.MIN_Y, Math.min((t.worldH - 8) << 16, s.y));
    }

    static long isqrt(long v) {
        if (v < 2) return v;
        long x = 1L << ((64 - Long.numberOfLeadingZeros(v)) / 2 + 1);
        while (true) {
            long y = (x + v / x) >> 1;
            if (y >= x) return x;
            x = y;
        }
    }
}
