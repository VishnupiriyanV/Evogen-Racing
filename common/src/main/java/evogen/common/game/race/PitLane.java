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

    /** A stop at the box (the tyre rule) takes this long: 2.5 s, a quick real stop. */
    public static final int STOP_TICKS = 75;
    /** The car stops when it is this close to its box (along the lane) and nearly still. */
    static final int STOP_TOL = 6;
    /** Asked to box, the autopilot takes the car this far (px, straight line) before the pit entry. */
    public static final int APPROACH = 900;

    /** Scratch for the aim point, one per thread: no allocation a tick. */
    private static final ThreadLocal<int[]> AIM_AT = ThreadLocal.withInitial(() -> new int[2]);

    /** The garage index of a car: its grid slot's pair (two cars a garage). */
    static int garageOf(CarState s, Track t) {
        return Math.min(t.garageXs.length - 1, s.slot / Paddock.CARS_PER_GARAGE);
    }

    /**
     * The box button, once per press: the first press calls the car in (the team picks the tyres); each further press
     * before the stop cycles the pick: soft, medium, hard, then back to the team's choice. Ignored in the box and on
     * the way out of a served stop.
     */
    static void pressBox(CarState s, boolean down) {
        boolean press = down && (s.pitFlags & CarState.PIT_HELD) == 0;
        s.pitFlags = down ? s.pitFlags | CarState.PIT_HELD : s.pitFlags & ~CarState.PIT_HELD;
        if (!press || s.pitStop > 0 || (s.pitFlags & CarState.PIT_SERVED) != 0) return;
        if ((s.pitFlags & CarState.PIT_REQUESTED) == 0) {
            s.pitFlags |= CarState.PIT_REQUESTED;
            return;
        }
        int next = ((s.pitFlags & CarState.PIT_CHOICE_MASK) >> CarState.PIT_CHOICE_SHIFT) + 1;
        s.pitFlags = (s.pitFlags & ~CarState.PIT_CHOICE_MASK) | (next % CarState.PIT_CHOICES) << CarState.PIT_CHOICE_SHIFT;
    }

    /**
     * End of a stop: the compound the driver picked, else the softest that lasts the rest of the race; then drive
     * out.
     */
    static void finishStop(CarState s, Track t) {
        long remaining = Math.max(0, (long) (t.laps - s.lap) * t.lapPx());
        int picked = CarState.pitChoice(s.pitFlags);
        s.compound = picked >= 0 ? picked : Tyres.nextFor(remaining);
        s.wear = 0;
        s.damage = 0;      // a new nose and the bodywork patched: the crew repairs what the damage rule broke
        s.frontWing = 0;
        s.pitFlags = (s.pitFlags & ~(CarState.PIT_REQUESTED | CarState.PIT_CHOICE_MASK)) | CarState.PIT_SERVED;
    }

    /** After a move: a car that asked to box and has reached its box nearly still starts its stop. */
    static void checkStop(CarState s, Track t) {
        if ((s.pitFlags & CarState.PIT_REQUESTED) == 0 || !t.hasPaddock() || s.slot < 0) return;
        int px = s.x >> 16, py = s.y >> 16;
        if (!t.inPaddock(px, py)) {
            return;
        }
        int g = garageOf(s, t);
        long box = t.paddockAlong(t.garageXs[g], t.garageYs[g]), a = t.paddockAlong(px, py);
        // reaching its box at pit-lane speed (within this tick's travel), the car brakes into it and the crew is on it
        if (Math.abs(box - a) <= STOP_TOL + (Math.abs(s.speed) >> 16) && Math.abs(s.speed) <= LIMIT + (LIMIT >> 3)) {
            s.pitStop = STOP_TICKS;
            s.speed = 0;
            s.lat = 0;
        }
    }

    /**
     * Asked to box (race, tyre rule) and coming up to the pit entry on the paddock's side: aim into the entry and slow
     * to the pit limit. Returns the buttons, or -1 when the car is not on its way in.
     */
    private static int approach(CarState s, Track t, int px, int py) {
        int ex = t.paddockXs[0], ey = t.paddockYs[0];
        long dx = ex - px, dy = ey - py;
        long d2 = dx * dx + dy * dy;
        if (d2 > (long) APPROACH * APPROACH) return -1;
        long cos = FixedTrig.cos(s.heading), sin = FixedTrig.sin(s.heading);
        if (cos * dx + sin * dy <= 0) return -1;                     // the entry is behind: missed it, try next lap
        int[] aim = t.paddockPoint(AIM * 2, t.halfWidth + FAST, AIM_AT.get());
        long d = Math.max(1, CarCollisions.isqrt(d2));
        // brake to the pit limit by the entry: speed for the distance left, never under the limit
        long want = Math.max(LIMIT, Math.min(CarSim.MAX_SPEED, CarCollisions.isqrt(2L * DECEL_Q16 * (d << 16)) + LIMIT));
        return steerTo(s, px, py, aim, want);
    }

    private static int steerTo(CarState s, int px, int py, int[] aim, long want) {
        long dx = (long) aim[0] - px, dy = (long) aim[1] - py;
        long d = Math.max(1, CarCollisions.isqrt(dx * dx + dy * dy));
        long cos = FixedTrig.cos(s.heading), sin = FixedTrig.sin(s.heading);
        long cross = (cos * dy - sin * dx) / d, dot = (cos * dx + sin * dy) / d;
        int b = 0;
        if (dot < 0) b |= cross >= 0 ? Buttons.LEFT : Buttons.RIGHT;
        else if (cross > STEER_DEAD) b |= Buttons.LEFT;
        else if (cross < -STEER_DEAD) b |= Buttons.RIGHT;
        if (s.speed < want) b |= Buttons.THROTTLE;
        else if (s.speed > want + (want >> 3)) b |= Buttons.BRAKE;
        return b;
    }

    /** The buttons the car is driven with this tick: the driver's own, or the autopilot's in the pit lane. */
    public static int drive(CarState s, Track t, int buttons) {
        // a race car on its way to the box drives itself whatever is pressed; otherwise no input = coast (garage release)
        boolean boxingNow = t.tyres && (s.pitFlags & CarState.PIT_REQUESTED) != 0;
        if ((buttons == 0 && !boxingNow) || s.slot < 0 || !t.hasPaddock() || t.garageXs.length == 0) return buttons;
        int px = s.x >> 16, py = s.y >> 16;
        int last = t.paddockXs.length - 1;
        long ex = px - t.paddockXs[last], ey = py - t.paddockYs[last];
        boolean pastExit = ex * ex + ey * ey < (long) Paddock.DEPTH * Paddock.DEPTH;
        if (!t.inPaddock(px, py) && !pastExit) {
            if (t.tyres && (s.pitFlags & CarState.PIT_REQUESTED) != 0) {
                int b = approach(s, t, px, py);
                if (b >= 0) return b;
            }
            if ((s.pitFlags & CarState.PIT_SERVED) != 0) s.pitFlags &= ~CarState.PIT_SERVED;   // back on track
            return buttons;
        }
        long out = t.distanceFromCentreline(px, py);
        // on the track side of the wall's line it is the driver's car, except just past the exit, until it is on the road
        boolean boxing = t.tyres && (s.pitFlags & CarState.PIT_REQUESTED) != 0;
        if (out < t.halfWidth + Paddock.PIT_WALL && !(pastExit && out > t.halfWidth - EXIT_ON_ROAD) && !boxing) return buttons;
        long total = t.paddockLength();
        long a = t.paddockAlong(px, py);
        int g = garageOf(s, t);
        long box = t.paddockAlong(t.garageXs[g], t.garageYs[g]);
        // in the lane, short of the box: in qualifying always (back to the garage), in a race only when stopping
        boolean stopping = !t.tyres || (s.pitFlags & CarState.PIT_REQUESTED) != 0;
        boolean inbound = stopping && a < box - 2 && out <= t.halfWidth + Paddock.LANE;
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
        int[] aim = t.paddockPoint(aimAlong, aimOut, AIM_AT.get());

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
