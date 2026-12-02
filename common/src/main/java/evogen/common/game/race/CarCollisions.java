package evogen.common.game.race;

import evogen.common.math.FixedTrig;

public final class CarCollisions {
    /** Grid slots keep at least 2 x this between car centres. */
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
    /**
     * Contact is a bump, not a brake: the cars swap the part of their velocity along the contact normal (equal
     * masses) with a little bounce, restitution {@link #BOUNCE_NUM}/{@link #BOUNCE_DEN}. Side by side that is a
     * sideways nudge the tyres soon catch, and forward speed is kept; nose to tail the car behind gives speed
     * to the one ahead. (A flat speed loss per tick of contact, whatever the angle, made wheel-to-wheel cars
     * bleed speed and bounce off each other every tick.) Rubbing costs a little: {@link #RUB_KEEP_NUM}/{@link #RUB_KEEP_DEN} per tick.
     */
    private static final int BOUNCE_NUM = 1, BOUNCE_DEN = 4;
    private static final int RUB_KEEP_NUM = 127, RUB_KEEP_DEN = 128;

    private CarCollisions() {}

    public static int resolve(CarState[] cars, Track t) {
        int touched = 0;
        long[] ca = new long[2 * CIRCLES], cb = new long[2 * CIRCLES], push = new long[3];
        for (int i = 0; i < cars.length; i++) {
            for (int j = i + 1; j < cars.length; j++) {
                CarState a = cars[i], b = cars[j];
                if (a == null || b == null) continue;
                circles(a, ca);
                circles(b, cb);
                if (!deepest(ca, cb, push)) continue;
                long half = push[2] / 2 + PUSH_MARGIN;   // rounding must not leave them touching
                int px = (int) ((push[0] * half) >> 16), py = (int) ((push[1] * half) >> 16);
                a.x -= px;
                a.y -= py;
                b.x += px;
                b.y += py;
                bump(a, b, push[0], push[1], t.damage);
                clamp(a, t);
                clamp(b, t);
                touched |= (1 << i) | (1 << j);
            }
        }
        return touched;
    }

    /** Velocity change of a contact along the unit normal (nx, ny, Q16.16) from a to b; damage when the track has the rule. */
    private static void bump(CarState a, CarState b, long nx, long ny, boolean damage) {
        long ca = FixedTrig.cos(a.heading), sa = FixedTrig.sin(a.heading);
        long cb = FixedTrig.cos(b.heading), sb = FixedTrig.sin(b.heading);
        long vax = (ca * a.speed - sa * a.lat) >> 16, vay = (sa * a.speed + ca * a.lat) >> 16;
        long vbx = (cb * b.speed - sb * b.lat) >> 16, vby = (sb * b.speed + cb * b.lat) >> 16;
        long closing = ((vbx - vax) * nx + (vby - vay) * ny) >> 16;   // < 0: b is coming towards a
        if (closing < 0) {
            if (damage) {   // both cars take the closing speed as their impact
                CarSim.hit(a, -closing);
                CarSim.hit(b, -closing);
                // the car whose nose points into the contact loses front wing too (a towards b along n, b along -n)
                if ((ca * nx + sa * ny) >> 16 > CarSim.NOSE_ON_COS) a.frontWing = CarSim.wing(a.frontWing, -closing);
                if (-(cb * nx + sb * ny) >> 16 > CarSim.NOSE_ON_COS) b.frontWing = CarSim.wing(b.frontWing, -closing);
            }
            long j = -closing * (BOUNCE_DEN + BOUNCE_NUM) / (2L * BOUNCE_DEN);
            long jx = (j * nx) >> 16, jy = (j * ny) >> 16;
            vax -= jx;
            vay -= jy;
            vbx += jx;
            vby += jy;
        }
        set(a, vax * RUB_KEEP_NUM / RUB_KEEP_DEN, vay * RUB_KEEP_NUM / RUB_KEEP_DEN, ca, sa);
        set(b, vbx * RUB_KEEP_NUM / RUB_KEEP_DEN, vby * RUB_KEEP_NUM / RUB_KEEP_DEN, cb, sb);
    }

    /** World velocity back into the car's frame; the sideways part is a slide the tyres catch over the next ticks. */
    private static void set(CarState s, long vx, long vy, long cos, long sin) {
        s.speed = (int) ((vx * cos + vy * sin) >> 16);
        s.lat = (int) ((vy * cos - vx * sin) >> 16);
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
