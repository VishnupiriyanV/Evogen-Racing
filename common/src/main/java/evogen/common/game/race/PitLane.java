package evogen.common.game.race;

import evogen.common.math.FixedTrig;

/**
 * The pit lane drives itself, like the pit limiter and auto-pit of a racing game: once a car is in the lane (past the
 * pit wall's line, inside the qualifying paddock) its inputs are replaced by this autopilot while the driver presses
 * anything (no input: it coasts, so the release stagger still holds a car in its garage). Coming in from the entry it
 * runs down the fast lane, moves to the working lane and stops at its box in front of its garage; then, and from a
 * start in the garage, it drives on along the lane and out onto the track at the exit. Pure function of the car and
 * the track, integer only, so the server, the predictor and the replays step it the same.
 *
 * Lane coordinates: "along" is the distance along the paddock's middle line from the entry (0) to the exit (its
 * length); "out" is the distance from the road's centreline.
 */
public final class PitLane {
    private PitLane() {}

    /** The pit speed limit, 80 km/h (Q16.16 px/tick). */
    public static final int LIMIT = 232_994;   // 80 km/h: 22.2 m/s x 4.8 px/m / 30 ticks, Q16
    /** Fast lane and working lane, distance past the road edge (the wall is at Paddock.PIT_WALL, garages at LANE). */
    static final int FAST = Paddock.PIT_WALL + Paddock.PIT_WALL_LANE_CLEAR + 10, WORK = Paddock.LANE - 14;
    /** The car moves to the working lane this far before its box. */
    static final int TO_WORK = 70;
    /** It aims this far ahead along the lane. */
    static final int AIM = 36;
    /** Braking to the box: speed (px/tick) = sqrt(2 * DECEL * distance) with DECEL 0.12 px/tick^2, at least CREEP. */
    private static final int DECEL_Q16 = 7864 * CarSim.SCALE_NUM / CarSim.SCALE_DEN, CREEP = 1 << 14;
    /** Past the exit the autopilot keeps the car until it is this far inside the road edge. */
    private static final int EXIT_ON_ROAD = 8;
    private static final int STEER_DEAD = 3770;   // Q16 sine of 3.3 degrees: smaller errors are left alone

    /** The buttons the car is driven with this tick: the driver's own, or the autopilot's in the pit lane. */
    public static int drive(CarState s, Track t, int buttons) {
        if (buttons == 0 || s.slot < 0 || !t.hasPaddock() || s.slot / Paddock.CARS_PER_GARAGE >= t.garageXs.length) return buttons;
        int px = s.x >> 16, py = s.y >> 16;
        int last = t.paddockXs.length - 1;
        long ex = px - t.paddockXs[last], ey = py - t.paddockYs[last];
        boolean pastExit = ex * ex + ey * ey < (long) Paddock.DEPTH * Paddock.DEPTH;
        if (!t.inPaddock(px, py) && !pastExit) return buttons;
        long out = t.distanceFromCentreline(px, py);
        // on the track side of the wall's line it is the driver's car, except just past the exit, until it is on the road
        if (out < t.halfWidth + Paddock.PIT_WALL && !(pastExit && out > t.halfWidth - EXIT_ON_ROAD)) return buttons;
        long[] lane = t.paddockFrame();
        long total = lane[0];
        long a = t.paddockAlong(px, py);
        int g = s.slot / Paddock.CARS_PER_GARAGE;
        long box = t.paddockAlong(t.garageXs[g], t.garageYs[g]);
        boolean inbound = a < box - 2 && out <= t.halfWidth + Paddock.LANE;   // in the lane, short of the box
        if (a < total - Paddock.END_MARGIN / 2 && out < t.halfWidth + Paddock.PIT_WALL) return buttons;
        long aimAlong = a + AIM;
        long aimOut;
        long want;   // target speed, Q16
        if (inbound) {
            aimAlong = Math.min(box, aimAlong);
            aimOut = t.halfWidth + (box - a < TO_WORK ? WORK : FAST);
            long dist = box - a;
            want = Math.max(CREEP, Math.min(LIMIT, CarCollisions.isqrt(2L * DECEL_Q16 * (dist << 16))));
        } else {
            // out of the garage into the working lane, along the fast lane, then onto the track over the last stretch
            long toEnd = total - aimAlong;   // judged at the aim point, so the car is turning onto the track by the exit
            aimOut = t.halfWidth + (out > t.halfWidth + Paddock.LANE - 4 ? WORK : FAST);
            if (toEnd < Paddock.END_MARGIN) aimOut = t.halfWidth + (FAST + EXIT_ON_ROAD * 2) * Math.max(0, toEnd) / Paddock.END_MARGIN - EXIT_ON_ROAD * 2;
            want = LIMIT;
        }
        int[] aim = t.paddockPoint(aimAlong, aimOut);

        long dx = (long) aim[0] - px, dy = (long) aim[1] - py;
        long d = Math.max(1, CarCollisions.isqrt(dx * dx + dy * dy));
        long cos = FixedTrig.cos(s.heading), sin = FixedTrig.sin(s.heading);
        long cross = (cos * dy - sin * dx) / d, dot = (cos * dx + sin * dy) / d;   // Q16 sin and cos of the error
        int b = 0;
        if (dot < 0) b |= cross >= 0 ? Buttons.LEFT : Buttons.RIGHT;   // aim behind: full lock round to it
        else if (cross > STEER_DEAD) b |= Buttons.LEFT;
        else if (cross < -STEER_DEAD) b |= Buttons.RIGHT;
        if (s.speed < want) b |= Buttons.THROTTLE;
        else if (s.speed > want + (want >> 3)) b |= Buttons.BRAKE;
        return b;
    }
}
