package evogen.common.game.race;

import evogen.common.math.Fixed;
import evogen.common.math.FixedTrig;

public final class CarSim {
    private CarSim() {}

    public static final int TICK_HZ = 30;

    /**
     * Real scale (2026-12-02): circuits are drawn and simulated at {@link Tracks#PX_PER_M_X100} / 100 = 4.8 px a metre,
     * the scale of the car model and of the road's width. Every speed, acceleration and grip below is its old value
     * times SCALE_NUM / SCALE_DEN (22/9 = 2.44), so top speed is 14.7 px/tick = 330 km/h. Angles, times and the feel of
     * the car are unchanged: every distance is 2.44 times longer. Arcade tracks (Neon Loop, custom tracks) are
     * enlarged by the same factor, so they play as before.
     */
    public static final int SCALE_NUM = 22, SCALE_DEN = 9;

    private static int scaled(long v) { return (int) (v * SCALE_NUM / SCALE_DEN); }

    public static final int MAX_SPEED          = scaled(6 << 16);
    public static final int OFFTRACK_MAX_SPEED = scaled(5 << 15);
    public static final int REVERSE_MAX        = scaled(2 << 16);
    /** Reverse, and the drag that brings an over-speed car (DRS closed, tow lost) back to its top speed. */
    public static final int ACCEL              = scaled(16384);     // 0.25 px/tick^2 before the scale
    /**
     * The engine's push falls with speed: {@link #ACCEL_LAUNCH} from a standstill down to {@link #ACCEL_TOP} at
     * {@link #MAX_SPEED} (linear between). 0 to top speed takes ~1.9 s instead of the old flat 0.8 s, so the
     * speed a corner is left at carries down the whole straight: a good exit is worth more than a late brake.
     */
    public static final int ACCEL_LAUNCH       = scaled(15729);     // 0.24 px/tick^2 before the scale
    public static final int ACCEL_TOP          = scaled(2621);      // 0.04 px/tick^2 before the scale
    public static final int BRAKE              = scaled(32768);
    public static final int FRICTION           = scaled(6554);
    public static final int OFFTRACK_FRICTION  = scaled(13107);
    public static final int OFFTRACK_DRAG      = scaled(26214);
    /** Angle per tick at full lock: unscaled, so the car turns as fast; its smallest circle is 2.44 times bigger. */
    public static final int TURN_RATE          = 728;
    public static final int TURN_FULL_SPEED    = scaled(2 << 16);

    public static final int MIN_X = 8 << 16, MAX_X = 952 << 16;
    public static final int MIN_Y = 8 << 16, MAX_Y = 532 << 16;

    /** Turn clamp equivalent of GRIP (speed x turn <= K, i.e. GRIP sideways); the bot's corner-speed maths. */
    public static final long GRIP_TURN_K = 239_252_019L * SCALE_NUM / SCALE_DEN;

    /**
     * Sideways grip in px/tick per tick (Q16.16): how much sideways velocity the tyres can cancel each
     * tick. 0.35 px/tick^2 before the scale (0.2 at first, 0.15 for a day, then 0.25: players still found it too
     * slippery): the car holds its line through every corner but the tightest at top speed, where it runs a little
     * wide. The arcade grip of tracks without a grip limit (Neon Loop) exceeds the most a full-lock turn can ask for,
     * so they never slide.
     */
    public static final int GRIP = scaled(22938);
    public static final int OFFTRACK_GRIP = scaled(16384);
    public static final int ARCADE_GRIP = scaled(1 << 16);
    /** Speed lost per tick while sliding (tyre scrub). */
    public static final int SLIDE_SCRUB = scaled(1966);

    /** The car's centre stays this far inside the barrier face (half a car's width; the car is 2.5 x 5 m). */
    public static final int BARRIER_CLEARANCE_PX = 6;
    /** Velocity kept per tick of barrier contact (as car-to-car contact: a scrape slows, it does not stop). */
    public static final int BARRIER_KEEP_NUM = 15, BARRIER_KEEP_DEN = 16;

    public static final int DRS_MAX_SPEED = scaled(471859);

    // Weather (Track.withWeather(Track.WET)): Q16.16 multipliers on grip and traction.
    public static final int WET_GRIP = 32768, WET_TRACTION = 42598;   // grip x0.50 (0.70 while dry grip was 0.25): wet laps ~8 % slower

    /**
     * Damage (only on a track with {@link Track#damage}): an impact faster than
     * {@link #DAMAGE_MIN_IMPACT} (Q16.16 px/tick into a barrier, or closing speed between two cars) adds
     * {@link #DAMAGE_PER_PX} percent per px/tick, so a scrape costs nothing and a head-on hit at top speed about
     * half the car. A fully damaged car loses {@link #DAMAGE_TOP_LOSS_PCT} % of its top speed and
     * {@link #DAMAGE_ACCEL_LOSS_PCT} % of its acceleration: slower, never undrivable. There is no repair.
     */
    public static final int DAMAGE_MAX = 100;
    public static final int DAMAGE_MIN_IMPACT = scaled(1 << 16);
    public static final int DAMAGE_PER_PX = 8;
    public static final int DAMAGE_TOP_LOSS_PCT = 30, DAMAGE_ACCEL_LOSS_PCT = 30;

    /** Adds the damage of an impact at {@code impact} Q16.16 px/tick; the caller checks the track's rule. */
    static void hit(CarState s, long impact) {
        if (impact < DAMAGE_MIN_IMPACT) return;
        // per px/tick of impact before the scale: the same hit costs the same damage
        s.damage = (int) Math.min(DAMAGE_MAX, s.damage + ((impact * DAMAGE_PER_PX * SCALE_DEN / SCALE_NUM) >> 16));
    }

    /** A hit is on the nose when the impact direction is within 45 degrees of the heading (cos 45 x 65536). */
    static final int NOSE_ON_COS = 46341;
    /** A wrecked front wing (100 %) costs this share of the cornering grip. */
    public static final int WING_GRIP_LOSS_PCT = 35;

    /** Front-wing damage after a nose-first impact (same scale as the body's). */
    static int wing(int wing, long impact) {
        if (impact < DAMAGE_MIN_IMPACT) return wing;
        return (int) Math.min(DAMAGE_MAX, wing + ((impact * DAMAGE_PER_PX * 2 * SCALE_DEN / SCALE_NUM) >> 16));
    }

    /** {@code value} less {@code lossPct} % of it at full damage, in proportion below that. */
    public static int damaged(int value, int damage, int lossPct) {
        return value - (int) ((long) value * damage * lossPct / (DAMAGE_MAX * 100L));
    }

    /**
     * Combined grip: what the engine or the brakes change the speed by this tick takes a share of the sideways
     * grip, {@link #COMBINED_PCT} % of it at full braking ({@link #BRAKE}) and in proportion below, never under
     * {@link #GRIP_FLOOR_PCT} %. Full braking leaves 0.105 of the road's 0.35: a car braked hard while turned in
     * slides wide, so brake in a straight line or trail the brake off (a pad's trigger) as the wheel goes in.
     * Full throttle out of a slow corner (0.2 px/tick^2) leaves 0.25: power on too early and the car runs wide.
     * Coasting keeps all of it. Proportional, so the wet (half the grip) loses the same share as the dry.
     * Arcade tracks (Neon Loop, grip 1.0) keep more than any turn asks for, so they still never slide.
     */
    public static final int COMBINED_PCT = 70, GRIP_FLOOR_PCT = 30;

    static int combined(int grip, int used) {
        int floor = grip * GRIP_FLOOR_PCT / 100;
        long lost = (long) grip * used * COMBINED_PCT / (100L * BRAKE);
        return (int) Math.max(floor, grip - lost);
    }

    /**
     * Gravity on a hill: the pull back down the slope, Q16.16 px/tick^2 per per mille of grade along the car's heading.
     * At 1000 per mille (45 degrees) it would be g sin 45 = 6.9 m/s^2, about 0.58 of the 0.24 px/tick^2 launch push
     * (an F1 car's ~12 m/s^2): Eau Rouge's 17 % costs 0.024 px/tick^2 uphill, more than half the engine's push at
     * top speed, and adds as much downhill, which lengthens braking. A flat track gives 0 (the pinned hash).
     */
    static final int GRAVITY_PER_MILLE = 9 * SCALE_NUM / SCALE_DEN;   // Q16.16: 0.58 * 0.24 * 65536 / 1000, scaled

    static int gravity(CarState s, Track t) {
        int seg = t.nearestSegment(s.x >> 16, s.y >> 16);
        int grade = t.gradeAt(seg);
        if (grade == 0) return 0;
        int j = (seg + 1) % t.xs.length;
        long dx = t.xs[j] - t.xs[seg], dy = t.ys[j] - t.ys[seg];
        long len = Math.max(1, CarCollisions.isqrt(dx * dx + dy * dy));
        long along = (FixedTrig.cos(s.heading) * dx + FixedTrig.sin(s.heading) * dy) / len;   // Q16 cos of the angle
        long pull = (long) grade * GRAVITY_PER_MILLE * along >> 16;
        return s.speed == 0 && Math.abs(pull) < ACCEL_LAUNCH ? 0 : (int) pull;   // parked: the brakes hold it
    }

    /** Engine push at {@code speed} (Q16.16 px/tick): ACCEL_LAUNCH at rest falling to ACCEL_TOP at MAX_SPEED. */
    public static int engine(int speed) {
        if (speed <= 0) return ACCEL_LAUNCH;
        if (speed >= MAX_SPEED) return ACCEL_TOP;
        return ACCEL_TOP + (int) ((long) (ACCEL_LAUNCH - ACCEL_TOP) * (MAX_SPEED - speed) / MAX_SPEED);
    }

    /** Tyre grip available this tick. */
    public static int gripOf(Track t, boolean onTrack) {
        if (!t.gripLimited) return ARCADE_GRIP;
        return onTrack ? GRIP : OFFTRACK_GRIP;
    }

    /**
     * Turning swings the nose by {@code turned} but the velocity keeps its direction in the world, so
     * in the car's frame it rotates the other way: part of it becomes sideways. The tyres cancel up to
     * {@code grip} of the sideways velocity per tick; the rest stays as a slide (the car drifts with
     * its nose pointing into the corner) and scrubs speed.
     */
    static boolean slide(CarState s, int turned, int grip) {
        if (turned != 0) {
            long c = FixedTrig.cos(turned & 0xFFFF), sn = FixedTrig.sin(turned & 0xFFFF);
            long along = s.speed, side = s.lat;
            s.speed = (int) ((along * c + side * sn) >> 16);
            s.lat = (int) ((side * c - along * sn) >> 16);
        }
        if (s.lat == 0) return false;
        boolean sliding = Math.abs(s.lat) > grip;
        s.lat = Fixed.approachZero(s.lat, grip);
        if (sliding) s.speed = Fixed.approachZero(s.speed, SLIDE_SCRUB);
        return sliding;
    }

    public static void step(CarState s, int buttons, boolean frozen, Track t) {
        step(s, buttons, frozen, t, false);
    }

    public static void step(CarState s, int buttons, boolean frozen, Track t, boolean drsAllowed) {
        step(s, buttons, frozen, t, drsAllowed, Slipstream.NONE);
    }

    /** towFactor: Q16.16 top-speed multiplier from {@link Slipstream} ({@link Slipstream#NONE} = no tow). */
    public static void step(CarState s, int buttons, boolean frozen, Track t, boolean drsAllowed, int towFactor) {
        if (frozen) return;
        if (t.tyres) {
            if ((buttons & Buttons.PIT) != 0 && (s.pitFlags & CarState.PIT_SERVED) == 0) s.pitFlags |= CarState.PIT_REQUESTED;
            if (s.pitStop > 0) {                   // in the box: the crew has the car
                s.speed = 0;
                s.lat = 0;
                if (--s.pitStop == 0) PitLane.finishStop(s, t);
                return;
            }
        }
        buttons = PitLane.drive(s, t, buttons);   // in the pit lane the car drives itself
        // levels: a digital input reads as full levels, so a keyboard steps exactly as it always has
        int thrL = Buttons.throttle(buttons), brkL = Buttons.brake(buttons), steerL = Buttons.steer(buttons);
        if (s.finished) { thrL = 0; brkL = 0; steerL = 0; }
        boolean thr = thrL > 0, brk = brkL > 0;

        boolean onTrack = t.isOnTrack(s.x >> 16, s.y >> 16);

        // part throttle holds a part of top speed: above it the car coasts as if off the throttle
        boolean held = thrL < Buttons.PEDAL_FULL && s.speed > (int) ((long) MAX_SPEED * thrL / Buttons.PEDAL_FULL);
        int before = s.speed;
        boolean ers = Ers.deploying(s, t, buttons, thr && !brk && !held);
        if (thr && !brk && !held) {
            int accel = engine(s.speed);
            if (ers) accel += Ers.ACCEL_BOOST;
            if (t.tyres) accel = (int) (((long) accel * Tyres.factor(s.compound, s.wear)) >> 16);
            if (t.weather == Track.WET) accel = (int) (((long) accel * WET_TRACTION) >> 16);
            if (s.damage != 0) accel = damaged(accel, s.damage, DAMAGE_ACCEL_LOSS_PCT);
            s.speed += accel * thrL / Buttons.PEDAL_FULL;
        } else if (brk && !thr) {
            s.speed -= ((s.speed > 0) ? BRAKE : ACCEL) * brkL / Buttons.PEDAL_FULL;
            if (t.tyres && s.speed >= 0) Ers.harvest(s, before);
        } else {
            s.speed = Fixed.approachZero(s.speed, onTrack ? FRICTION : OFFTRACK_FRICTION);
        }
        s.speed -= gravity(s, t);   // before the top-speed clamps: a hill changes how fast you get there, not the limit
        if (!drsAllowed || brk || s.finished) s.drsOpen = false;
        else if ((buttons & Buttons.ACTION) != 0) s.drsOpen = true;
        int top = s.drsOpen ? DRS_MAX_SPEED : MAX_SPEED;
        if (ers) {
            top = top * Ers.TOP_PCT / 100;
            s.battery -= Ers.DRAIN;
        }
        if (towFactor != Slipstream.NONE) top = (int) (((long) top * towFactor) >> 16);
        if (s.damage != 0) top = damaged(top, s.damage, DAMAGE_TOP_LOSS_PCT);
        if (t.tyres) top = (int) (((long) top * Tyres.topFactor(s.compound, s.wear)) >> 16);
        int maxF = onTrack ? top : OFFTRACK_MAX_SPEED;
        if (s.speed > maxF) s.speed = Math.max(maxF, s.speed - (onTrack ? ACCEL : OFFTRACK_DRAG));
        if (s.speed > top) s.speed = top;
        if (s.speed < -REVERSE_MAX) s.speed = -REVERSE_MAX;

        int turned = 0;
        if (steerL != 0 && s.speed != 0) {
            int abs = Math.abs(s.speed);
            int turn = (int) ((long) TURN_RATE * Math.min(abs, TURN_FULL_SPEED) / TURN_FULL_SPEED);
            if (s.speed < 0) steerL = -steerL;
            turned = turn * steerL / Buttons.STEER_FULL;
            s.heading = (s.heading + turned) & 0xFFFF;
        }
        int grip = gripOf(t, onTrack);
        if (t.tyres) grip = (int) (((long) grip * Tyres.factor(s.compound, s.wear)) >> 16);
        if (s.frontWing != 0) grip = damaged(grip, s.frontWing, WING_GRIP_LOSS_PCT);
        if (t.weather == Track.WET) grip = (int) (((long) grip * WET_GRIP) >> 16);
        // the tyres share one budget: what the engine or the brakes used this tick is not there for cornering
        boolean pedal = (thr && !brk && !held) || (brk && !thr);
        if (pedal) grip = combined(grip, Math.abs(s.speed - before));
        slide(s, turned, grip);

        s.x += (int) (((long) FixedTrig.cos(s.heading) * s.speed - (long) FixedTrig.sin(s.heading) * s.lat) >> 16);
        s.y += (int) (((long) FixedTrig.sin(s.heading) * s.speed + (long) FixedTrig.cos(s.heading) * s.lat) >> 16);

        barrier(s, t);
        if (t.tyres) {
            s.wear = Math.min(Tyres.WEAR_CAP, s.wear + Tyres.wearFor(s.compound, s.speed));
            PitLane.checkStop(s, t);
        }

        int maxX = (t.worldW - 8) << 16, maxY = (t.worldH - 8) << 16;
        if (s.x < MIN_X || s.x > maxX || s.y < MIN_Y || s.y > maxY) {
            s.x = Fixed.clamp(s.x, MIN_X, maxX);
            s.y = Fixed.clamp(s.y, MIN_Y, maxY);
            s.speed = 0;
            s.lat = 0;
        }

        if (!s.finished && passesCheckpoint(s, t)) {
            if (s.nextCp == 0) {
                s.lap++;
                if (s.lap >= t.laps) s.finished = true;
            }
            s.nextCp = (s.nextCp + 1) % t.checkpointCount();
        }
    }

    /**
     * In the checkpoint's gate; in a race pit lane (the tyre rule) the car is timed at its point on the centreline, as
     * the real timing line crosses the pit lane (the lane runs beside the start line, outside the gate).
     */
    /** Scratch for passesCheckpoint, one per thread (the server loop, a predictor, bot threads): no allocation a tick. */
    private static final ThreadLocal<long[]> FOOT = ThreadLocal.withInitial(() -> new long[2]);

    static boolean passesCheckpoint(CarState s, Track t) {
        int px = s.x >> 16, py = s.y >> 16;
        if (t.inCheckpoint(s.nextCp, px, py)) return true;
        if (!t.tyres || !t.inPaddock(px, py)) return false;
        long[] c = FOOT.get();
        t.nearestCentrelinePoint(s.x, s.y, c);
        return t.inCheckpoint(s.nextCp, (int) (c[0] >> 16), (int) (c[1] >> 16));
    }

    /**
     * The barriers: a car whose centre ends a tick past {@link Track#barrierDistance()} (less half a car)
     * from the centreline is put back on the barrier line, loses the part of its velocity going into
     * the barrier (it scrapes along it) and 1/16 of the rest. Returns true on a hit.
     * With the damage rule the speed into the barrier is the impact.
     */
    static boolean barrier(CarState s, Track t) {
        long[] c = new long[2];
        t.nearestCentrelinePoint(s.x, s.y, c);
        long dx = s.x - c[0], dy = s.y - c[1];
        // along the paddock the barrier stands behind the garages
        boolean paddock = t.inPaddock(s.x >> 16, s.y >> 16);
        int face = paddock ? t.halfWidth + Paddock.DEPTH : t.barrierDistance();
        long lim = (long) (face - BARRIER_CLEARANCE_PX) << 16;
        long d2 = dx * dx + dy * dy;
        // the pit wall between the track and the lane: a face either way, chosen by which side the car is on
        boolean inward = false;
        if (paddock && t.pitWallSpan(s.x >> 16, s.y >> 16)) {
            long wall = (long) (t.halfWidth + Paddock.PIT_WALL) << 16;
            long split = wall + ((long) (Paddock.PIT_WALL_LANE_CLEAR - BARRIER_CLEARANCE_PX) << 15);
            long lane = wall + ((long) Paddock.PIT_WALL_LANE_CLEAR << 16);
            if (d2 < split * split) {
                lim = wall - ((long) BARRIER_CLEARANCE_PX << 16);
            } else if (d2 < lane * lane) {
                lim = lane;
                inward = true;
            }
        }
        if (inward ? d2 >= lim * lim : d2 <= lim * lim) return false;
        long d = Math.max(1, CarCollisions.isqrt(d2));
        s.x = (int) (c[0] + dx * lim / d);
        s.y = (int) (c[1] + dy * lim / d);
        long nx = (dx << 16) / d, ny = (dy << 16) / d;
        if (inward) {   // the lane side of the pit wall faces away from the track
            nx = -nx;
            ny = -ny;
        }
        long cos = FixedTrig.cos(s.heading), sin = FixedTrig.sin(s.heading);
        long vx = (cos * s.speed - sin * s.lat) >> 16, vy = (sin * s.speed + cos * s.lat) >> 16;
        long vn = (vx * nx + vy * ny) >> 16;
        if (vn > 0) {
            if (t.damage) {
                hit(s, vn);
                // nose into the wall: the front wing takes it too
                if ((cos * nx + sin * ny) >> 16 > NOSE_ON_COS) s.frontWing = wing(s.frontWing, vn);
            }
            vx -= (vn * nx) >> 16;
            vy -= (vn * ny) >> 16;
        }
        vx = vx * BARRIER_KEEP_NUM / BARRIER_KEEP_DEN;
        vy = vy * BARRIER_KEEP_NUM / BARRIER_KEEP_DEN;
        s.speed = (int) ((vx * cos + vy * sin) >> 16);
        s.lat = t.gripLimited ? (int) ((vy * cos - vx * sin) >> 16) : 0;   // arcade tracks never slide
        return true;
    }
}
