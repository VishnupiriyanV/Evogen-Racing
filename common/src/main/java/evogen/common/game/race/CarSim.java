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

    public static final long GRIP_TURN_K = 136_713_000L;

    public static final int DRS_MAX_SPEED = 471859;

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
        if (towFactor != Slipstream.NONE) top = (int) (((long) top * towFactor) >> 16);
        int maxF = onTrack ? top : OFFTRACK_MAX_SPEED;
        if (s.speed > maxF) s.speed = Math.max(maxF, s.speed - (onTrack ? ACCEL : OFFTRACK_DRAG));
        if (s.speed > top) s.speed = top;
        if (s.speed < -REVERSE_MAX) s.speed = -REVERSE_MAX;

        if (steer != 0 && s.speed != 0) {
            int abs = Math.abs(s.speed);
            int turn = (int) ((long) TURN_RATE * Math.min(abs, TURN_FULL_SPEED) / TURN_FULL_SPEED);
            if (t.gripLimited) turn = (int) Math.min(turn, GRIP_TURN_K / abs);
            if (s.speed < 0) steer = -steer;
            s.heading = (s.heading + steer * turn) & 0xFFFF;
        }

        s.x += (int) (((long) FixedTrig.cos(s.heading) * s.speed) >> 16);
        s.y += (int) (((long) FixedTrig.sin(s.heading) * s.speed) >> 16);

        int maxX = (t.worldW - 8) << 16, maxY = (t.worldH - 8) << 16;
        if (s.x < MIN_X || s.x > maxX || s.y < MIN_Y || s.y > maxY) {
            s.x = Fixed.clamp(s.x, MIN_X, maxX);
            s.y = Fixed.clamp(s.y, MIN_Y, maxY);
            s.speed = 0;
        }

        if (!s.finished && t.inCheckpoint(s.nextCp, s.x >> 16, s.y >> 16)) {
            if (s.nextCp == 0) {
                s.lap++;
                if (s.lap >= t.laps) s.finished = true;
            }
            s.nextCp = (s.nextCp + 1) % t.checkpointCount();
        }
    }
}
