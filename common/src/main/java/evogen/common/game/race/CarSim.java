package evogen.common.game.race;

import evogen.common.math.Fixed;
import evogen.common.math.FixedTrig;

public final class CarSim {
    private CarSim() {}

    public static final int TICK_HZ = 30;

    public static final int MAX_SPEED          = 6 << 16;
    public static final int OFFTRACK_MAX_SPEED = 5 << 15;
    public static final int REVERSE_MAX        = 2 << 16;
    public static final int ACCEL              = 16384;     // 0.25 px/tick^2 -> full speed in 0.8 s
    public static final int BRAKE              = 32768;
    public static final int FRICTION           = 6554;
    public static final int OFFTRACK_FRICTION  = 13107;
    public static final int OFFTRACK_DRAG      = 26214;
    public static final int TURN_RATE          = 728;
    public static final int TURN_FULL_SPEED    = 2 << 16;

    public static final int MIN_X = 8 << 16, MAX_X = 952 << 16;
    public static final int MIN_Y = 8 << 16, MAX_Y = 532 << 16;

    /** Turn clamp equivalent of GRIP (speed x turn <= K, i.e. 0.15 px/tick^2 sideways); the bot's corner-speed maths. */
    public static final long GRIP_TURN_K = 102_534_750L;

    /**
     * Sideways grip in px/tick per tick (Q16.16): how much sideways velocity the tyres can cancel each
     * tick. 0.15 px/tick^2 (was 0.2): corners need more braking and a car carried in too fast slides wide;
     * above the limit the nose still turns and the car slides. The arcade grip of tracks without a grip limit
     * (Neon Loop) exceeds the most a full-lock turn can ask for (6 px/tick x 0.07 rad = 0.42), so they never slide.
     */
    public static final int GRIP = 9830;
    public static final int OFFTRACK_GRIP = 6554;
    public static final int ARCADE_GRIP = 1 << 16;
    /** Speed lost per tick while sliding (tyre scrub); small, so a slide keeps going. */
    public static final int SLIDE_SCRUB = 1311;

    /** The car's centre stays this far inside the barrier face (half a car's width). */
    public static final int BARRIER_CLEARANCE_PX = 6;
    /** Velocity kept per tick of barrier contact (as car-to-car contact: a scrape slows, it does not stop). */
    public static final int BARRIER_KEEP_NUM = 15, BARRIER_KEEP_DEN = 16;

    public static final int DRS_MAX_SPEED = 471859;

    // Tyres (E-GAME-4, only on a track made with Track.withTyres()).
    public static final int WEAR_MAX = 65535;
    /** Wear per tick: |speed| >> WEAR_SPEED_SHIFT (12 at top speed), plus |lat| >> WEAR_SLIDE_SHIFT while sliding. */
    public static final int WEAR_SPEED_SHIFT = 15, WEAR_SLIDE_SHIFT = 12;
    /** Fully worn tyres keep 1 - x/65536 of their grip and traction (x = 0.60 and 0.50), in proportion to wear. */
    public static final int WEAR_GRIP_LOSS = 39322, WEAR_ACCEL_LOSS = 32768;
    /** 3 s stationary in the pit box = new tyres. */
    public static final int PIT_STOP_TICKS = 3 * TICK_HZ;
    /** Pit lane speed limit: 4 px/tick (120 px/s). */
    public static final int PIT_MAX_SPEED = 4 << 16;

    // Weather (E-GAME-5, Track.withWeather(Track.WET)): Q16.16 multipliers on grip and traction.
    public static final int WET_GRIP = 45875, WET_TRACTION = 42598;   // grip 0.70 (was 0.60 before the dry grip dropped to 0.15)

    // Kart mode (E-GAME-7, Track.withKart()): boost lasts 1.5 s (top speed x 1.3, double throttle), shield 5 s.
    public static final int BOOST_TICKS = 45, SHIELD_TICKS = 150, BOOST_TOP = 85197;

    /** Kart: ACTION with an item in hand uses it (boost and shield act here; KartItems drops the oil). */
    static void useItem(CarState s, int buttons) {
        s.usedItem = KartItems.NONE;
        if ((buttons & Buttons.ACTION) == 0 || s.item == KartItems.NONE || s.finished) return;
        if (s.item == KartItems.BOOST) s.boostTicks = BOOST_TICKS;
        else if (s.item == KartItems.SHIELD) s.shieldTicks = SHIELD_TICKS;
        s.usedItem = s.item;
        s.item = KartItems.NONE;
    }

    /** Tyre grip available this tick. */
    public static int gripOf(Track t, boolean onTrack) {
        if (!t.gripLimited) return ARCADE_GRIP;
        return onTrack ? GRIP : OFFTRACK_GRIP;
    }

    /** Grip after wear: the full grip scaled down by up to {@link #WEAR_GRIP_LOSS}. */
    public static int gripOf(Track t, boolean onTrack, int tyreWear) {
        int g = gripOf(t, onTrack);
        return tyreWear == 0 ? g : wearScaled(g, tyreWear, WEAR_GRIP_LOSS);
    }

    static int wearScaled(int v, int wear, int loss) {
        long keep = 65536L - ((long) wear * loss >> 16);
        return (int) ((v * keep) >> 16);
    }

    /** Wear, and the pit stop: standing still in the box for {@link #PIT_STOP_TICKS} fits new tyres. */
    static void tyres(CarState s, Track t, boolean sliding) {
        if (!t.tyres) return;
        if (!s.finished) {
            int w = (Math.abs(s.speed) >> WEAR_SPEED_SHIFT) + (sliding ? Math.abs(s.lat) >> WEAR_SLIDE_SHIFT : 0);
            s.tyreWear = Math.min(WEAR_MAX, s.tyreWear + w);
        }
        if (s.speed == 0 && s.lat == 0 && t.inPitBox(s.x >> 16, s.y >> 16)) {
            if (++s.pitTicks >= PIT_STOP_TICKS) {
                s.tyreWear = 0;
                s.pitTicks = 0;
            }
        } else {
            s.pitTicks = 0;
        }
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
        boolean thr = (buttons & Buttons.THROTTLE) != 0;
        boolean brk = (buttons & Buttons.BRAKE) != 0;
        int steer = ((buttons & Buttons.LEFT) != 0 ? 1 : 0) - ((buttons & Buttons.RIGHT) != 0 ? 1 : 0);
        if (s.finished) { thr = false; brk = false; steer = 0; }

        boolean onTrack = t.isOnTrack(s.x >> 16, s.y >> 16);
        if (t.kart) {
            drsAllowed = false; // ACTION is the item button in kart mode
            useItem(s, buttons);
        }

        if (thr && !brk) {
            int accel = t.tyres ? wearScaled(ACCEL, s.tyreWear, WEAR_ACCEL_LOSS) : ACCEL;
            if (t.weather == Track.WET) accel = (int) (((long) accel * WET_TRACTION) >> 16);
            if (s.boostTicks > 0) accel *= 2;
            s.speed += accel;
        } else if (brk && !thr) {
            s.speed -= (s.speed > 0) ? BRAKE : ACCEL;
        } else {
            s.speed = Fixed.approachZero(s.speed, onTrack ? FRICTION : OFFTRACK_FRICTION);
        }
        if (!drsAllowed || brk || s.finished) s.drsOpen = false;
        else if ((buttons & Buttons.ACTION) != 0) s.drsOpen = true;
        int top = s.drsOpen ? DRS_MAX_SPEED : MAX_SPEED;
        if (towFactor != Slipstream.NONE) top = (int) (((long) top * towFactor) >> 16);
        if (s.boostTicks > 0) {
            top = (int) (((long) top * BOOST_TOP) >> 16);
            s.boostTicks--;
        }
        if (s.shieldTicks > 0) s.shieldTicks--;
        if (t.tyres && t.inPitLane(s.x >> 16, s.y >> 16)) top = Math.min(top, PIT_MAX_SPEED);
        int maxF = onTrack ? top : OFFTRACK_MAX_SPEED;
        if (s.speed > maxF) s.speed = Math.max(maxF, s.speed - (onTrack ? ACCEL : OFFTRACK_DRAG));
        if (s.speed > top) s.speed = top;
        if (s.speed < -REVERSE_MAX) s.speed = -REVERSE_MAX;

        int turned = 0;
        if (steer != 0 && s.speed != 0) {
            int abs = Math.abs(s.speed);
            int turn = (int) ((long) TURN_RATE * Math.min(abs, TURN_FULL_SPEED) / TURN_FULL_SPEED);
            if (s.speed < 0) steer = -steer;
            turned = steer * turn;
            s.heading = (s.heading + turned) & 0xFFFF;
        }
        int grip = t.tyres ? gripOf(t, onTrack, s.tyreWear) : gripOf(t, onTrack);
        if (t.weather == Track.WET) grip = (int) (((long) grip * WET_GRIP) >> 16);
        boolean sliding = slide(s, turned, grip);

        s.x += (int) (((long) FixedTrig.cos(s.heading) * s.speed - (long) FixedTrig.sin(s.heading) * s.lat) >> 16);
        s.y += (int) (((long) FixedTrig.sin(s.heading) * s.speed + (long) FixedTrig.cos(s.heading) * s.lat) >> 16);

        barrier(s, t);

        int maxX = (t.worldW - 8) << 16, maxY = (t.worldH - 8) << 16;
        if (s.x < MIN_X || s.x > maxX || s.y < MIN_Y || s.y > maxY) {
            s.x = Fixed.clamp(s.x, MIN_X, maxX);
            s.y = Fixed.clamp(s.y, MIN_Y, maxY);
            s.speed = 0;
            s.lat = 0;
        }
        tyres(s, t, sliding);

        if (!s.finished && t.inCheckpoint(s.nextCp, s.x >> 16, s.y >> 16)) {
            if (s.nextCp == 0) {
                s.lap++;
                if (s.lap >= t.laps) s.finished = true;
            }
            s.nextCp = (s.nextCp + 1) % t.checkpointCount();
        }
    }

    /**
     * The barriers: a car whose centre ends a tick past {@link Track#barrierDistance()} (less half a car)
     * from the centreline is put back on the barrier line, loses the part of its velocity going into
     * the barrier (it scrapes along it) and 1/16 of the rest. Returns true on a hit.
     */
    static boolean barrier(CarState s, Track t) {
        if (t.inPitArea(s.x >> 16, s.y >> 16)) return false;
        long[] c = new long[2];
        t.nearestCentrelinePoint(s.x, s.y, c);
        long dx = s.x - c[0], dy = s.y - c[1];
        long lim = (long) (t.barrierDistance() - BARRIER_CLEARANCE_PX) << 16;
        long d2 = dx * dx + dy * dy;
        if (d2 <= lim * lim) return false;
        long d = CarCollisions.isqrt(d2);
        s.x = (int) (c[0] + dx * lim / d);
        s.y = (int) (c[1] + dy * lim / d);
        long nx = (dx << 16) / d, ny = (dy << 16) / d;
        long cos = FixedTrig.cos(s.heading), sin = FixedTrig.sin(s.heading);
        long vx = (cos * s.speed - sin * s.lat) >> 16, vy = (sin * s.speed + cos * s.lat) >> 16;
        long vn = (vx * nx + vy * ny) >> 16;
        if (vn > 0) {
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
