package evogen.common.game.race;

import evogen.common.math.Fixed;
import evogen.common.math.FixedTrig;

/**
 * Slipstream (tow): a car running in another car's wake gets a higher top speed.
 * The wake is a box behind the leading car: up to {@link #RANGE_PX} behind it along its heading,
 * at most {@link #HALF_WIDTH_PX} to either side, and the follower's heading within
 * {@link #MAX_HEADING_DIFF} (±8°) of the leader's. Integer-only so server and client agree.
 */
public final class Slipstream {
    private Slipstream() {}

    /** Factor passed to {@link CarSim#step} meaning "no tow" (exactly 1.0 in Q16.16). */
    public static final int NONE = Fixed.ONE;
    /** Top speed × 1.06 in Q16.16 (65536 × 1.06 = 69468.16). */
    public static final int TOW = 69468;
    public static final int RANGE_PX = 90 * CarSim.SCALE_NUM / CarSim.SCALE_DEN;   // 220 px, 46 m at real scale
    /** Half the wake's width: a car is 15 px wide, so 14 px either side of the leader's centre line. */
    public static final int HALF_WIDTH_PX = 14;
    /** 8° as a binary angle: 8 / 360 × 65536 = 1456. */
    public static final int MAX_HEADING_DIFF = 1456;
    private static final long RANGE_Q = (long) RANGE_PX << 16;
    private static final long HALF_WIDTH_Q = (long) HALF_WIDTH_PX << 16;
    private static final int HALF_TURN = 1 << 15;

    /** True when a car at (x, y, heading) sits in the wake of a car at (lx, ly, lheading). All Q16.16 / binary angles. */
    public static boolean inWake(int x, int y, int heading, int lx, int ly, int lheading) {
        int dh = ((heading - lheading + HALF_TURN) & 0xFFFF) - HALF_TURN;
        if (Math.abs(dh) > MAX_HEADING_DIFF) return false;
        long dx = (long) lx - x, dy = (long) ly - y;
        long cos = FixedTrig.cos(lheading), sin = FixedTrig.sin(lheading);
        long ahead = (dx * cos + dy * sin) >> 16;
        if (ahead <= 0 || ahead > RANGE_Q) return false;
        long side = (-dx * sin + dy * cos) >> 16;
        return Math.abs(side) <= HALF_WIDTH_Q;
    }

    /** Tow factor for {@code me} given the other cars (nulls, {@code me} itself and finished cars are skipped). */
    public static int towFactor(CarState me, CarState[] cars) {
        if (me == null || me.finished) return NONE;
        for (CarState o : cars) {
            if (o == null || o == me || o.finished) continue;
            if (inWake(me.x, me.y, me.heading, o.x, o.y, o.heading)) return TOW;
        }
        return NONE;
    }

    /** Tow factor against {@code n} other cars given as Q16.16 positions and binary-angle headings. */
    public static int towFactor(CarState me, int[] xs, int[] ys, int[] headings, int n) {
        if (me == null || me.finished) return NONE;
        for (int i = 0; i < n; i++) {
            if (inWake(me.x, me.y, me.heading, xs[i], ys[i], headings[i])) return TOW;
        }
        return NONE;
    }
}
