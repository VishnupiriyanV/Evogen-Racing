package party.common.game.race;

import party.common.math.Fixed;
import party.common.math.FixedTrig;

/**
 * Deterministic arcade car physics. ONE call = ONE 30 Hz tick = ONE input.
 * Shared verbatim by server (authority) and client (prediction + reconciliation replay).
 * Integer/fixed-point only. Never read a clock in here. Never use float/double in here.
 * Cars do not collide with each other (ghost cars) - shared physics is King of the Hill's job.
 */
public final class CarSim {
    private CarSim() {}

    public static final int TICK_HZ = 30;

    // All speeds are Q16.16 px/tick. 65536 = 1 px/tick = 30 px/s.
    public static final int MAX_SPEED          = 6 << 16;   // 180 px/s on track
    public static final int OFFTRACK_MAX_SPEED = 5 << 15;   // 2.5 px/tick =  75 px/s
    public static final int REVERSE_MAX        = 2 << 16;
    public static final int ACCEL              = 16384;     // 0.25 px/tick^2 -> full speed in 0.8 s
    public static final int BRAKE              = 32768;     // 0.5
    public static final int FRICTION           = 6554;      // ~0.1, coasting
    public static final int OFFTRACK_FRICTION  = 13107;     // ~0.2
    public static final int OFFTRACK_DRAG      = 26214;     // ~0.4, extra decel while above off-track max
    public static final int TURN_RATE          = 728;       // binary-angle units per tick at full grip (~4 deg)
    public static final int TURN_FULL_SPEED    = 2 << 16;   // below this speed, steering is proportionally weaker

    public static final int MIN_X = 8 << 16, MAX_X = 952 << 16;
    public static final int MIN_Y = 8 << 16, MAX_Y = 532 << 16;

    /**
     * Advance one car by one tick.
     * @param frozen true during the countdown (inputs ignored, car does not move)
     */
    /**
     * Grip limit (gripLimited tracks): lateral acceleration v * omega may not exceed 0.2 px/tick^2.
     * In binary-angle units per tick: maxTurn = K / speed with K = 0.2 * (65536 / 2pi) * 65536.
     * At full speed that is 347 units (a 180 px radius); the full 728 is only reachable below ~3 px/tick.
     */
    public static final long GRIP_TURN_K = 136_713_000L;

    /** DRS: 20 % more top speed with the flap open (7.2 px/tick = 216 px/s). */
    public static final int DRS_MAX_SPEED = 471859;

    /** Without DRS, exactly as before (the reference hash depends on this). */
    public static void step(CarState s, int buttons, boolean frozen, Track t) {
        step(s, buttons, frozen, t, false);
    }

    /**
     * drsAllowed: the server says this car may use DRS here (in a zone, within a second of the car
     * ahead). ACTION opens the flap; braking, or leaving the allowance, closes it.
     */
    public static void step(CarState s, int buttons, boolean frozen, Track t, boolean drsAllowed) {
        if (frozen) return;
        boolean thr = (buttons & Buttons.THROTTLE) != 0;
        boolean brk = (buttons & Buttons.BRAKE) != 0;
        int steer = ((buttons & Buttons.LEFT) != 0 ? 1 : 0) - ((buttons & Buttons.RIGHT) != 0 ? 1 : 0);
        if (s.finished) { thr = false; brk = false; steer = 0; }   // finished cars coast to a stop

        boolean onTrack = t.isOnTrack(s.x >> 16, s.y >> 16);

        // ---- longitudinal ----
        if (thr && !brk) {
            s.speed += ACCEL;
        } else if (brk && !thr) {
            s.speed -= (s.speed > 0) ? BRAKE : ACCEL;
        } else {
            s.speed = Fixed.approachZero(s.speed, onTrack ? FRICTION : OFFTRACK_FRICTION);
        }
        if (!drsAllowed || brk || s.finished) s.drsOpen = false;
        else if ((buttons & Buttons.ACTION) != 0) s.drsOpen = true;
        int top = s.drsOpen ? DRS_MAX_SPEED : MAX_SPEED;
        int maxF = onTrack ? top : OFFTRACK_MAX_SPEED;
        if (s.speed > maxF) s.speed = Math.max(maxF, s.speed - (onTrack ? ACCEL : OFFTRACK_DRAG));
        if (s.speed > top) s.speed = top;
        if (s.speed < -REVERSE_MAX) s.speed = -REVERSE_MAX;

        // ---- steering (weaker at low speed, inverted when reversing) ----
        if (steer != 0 && s.speed != 0) {
            int abs = Math.abs(s.speed);
            int turn = (int) ((long) TURN_RATE * Math.min(abs, TURN_FULL_SPEED) / TURN_FULL_SPEED);
            if (t.gripLimited) turn = (int) Math.min(turn, GRIP_TURN_K / abs);
            if (s.speed < 0) steer = -steer;
            s.heading = (s.heading + steer * turn) & 0xFFFF;
        }

        // ---- integrate ----
        s.x += (int) (((long) FixedTrig.cos(s.heading) * s.speed) >> 16);
        s.y += (int) (((long) FixedTrig.sin(s.heading) * s.speed) >> 16);

        // ---- world bounds ----
        // bounds come from the track's world size; for the 960x540 Neon Loop they equal MIN_X..MAX_Y
        int maxX = (t.worldW - 8) << 16, maxY = (t.worldH - 8) << 16;
        if (s.x < MIN_X || s.x > maxX || s.y < MIN_Y || s.y > maxY) {
            s.x = Fixed.clamp(s.x, MIN_X, maxX);
            s.y = Fixed.clamp(s.y, MIN_Y, maxY);
            s.speed = 0;
        }

        // ---- checkpoints & laps ----
        if (!s.finished && t.inCheckpoint(s.nextCp, s.x >> 16, s.y >> 16)) {
            if (s.nextCp == 0) {
                s.lap++;
                if (s.lap >= t.laps) s.finished = true;
            }
            s.nextCp = (s.nextCp + 1) % t.checkpointCount();
        }
    }
}
