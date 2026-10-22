package party.common.game.hunt;

import party.common.game.race.Buttons;
import party.common.math.Fixed;
import party.common.math.FixedTrig;

public final class HuntSim {
    public static final int HUNTER_SPEED = 4 << 16;
    public static final int HIDER_SPEED = 4 << 16;
    public static final int RADIUS = 10;
    public static final int TURN_RATE = 4096;
    public static final int TAG_RANGE = 26;

    private static final int R = RADIUS << 16;
    private static final int EIGHTH = 8192;

    private HuntSim() {}

    public static void step(HuntState s, int buttons, boolean hunter, boolean frozen) {
        if (frozen) return;
        int dx = ((buttons & Buttons.RIGHT) != 0 ? 1 : 0) - ((buttons & Buttons.LEFT) != 0 ? 1 : 0);
        int dy = ((buttons & Buttons.THROTTLE) != 0 ? 1 : 0) - ((buttons & Buttons.BRAKE) != 0 ? 1 : 0);
        if (dx == 0 && dy == 0) return;
        int target = directionAngle(dx, dy);
        s.heading = turnToward(s.heading, target, TURN_RATE);
        int speed = hunter ? HUNTER_SPEED : HIDER_SPEED;
        int vx = Fixed.mul(speed, FixedTrig.cos(target));
        int vy = Fixed.mul(speed, FixedTrig.sin(target));
        s.x = Fixed.clamp(s.x + vx, R, (HuntMap.WIDTH << 16) - R);
        if (!s.ghost) resolveX(s, vx);
        s.y = Fixed.clamp(s.y + vy, R, (HuntMap.HEIGHT << 16) - R);
        if (!s.ghost) resolveY(s, vy);
    }

    public static int directionAngle(int dx, int dy) {
        if (dy == 0) return dx > 0 ? 0 : 4 * EIGHTH;
        if (dx == 0) return dy > 0 ? 2 * EIGHTH : 6 * EIGHTH;
        if (dy > 0) return dx > 0 ? EIGHTH : 3 * EIGHTH;
        return dx > 0 ? 7 * EIGHTH : 5 * EIGHTH;
    }

    public static int turnToward(int heading, int target, int rate) {
        int diff = (short) (target - heading);
        if (diff > rate) diff = rate;
        else if (diff < -rate) diff = -rate;
        return (heading + diff) & 0xFFFF;
    }

    private static void resolveX(HuntState s, int vx) {
        for (int[] w : HuntMap.WALLS) {
            if (!overlaps(s, w)) continue;
            s.x = vx > 0 ? (w[0] << 16) - R : ((w[0] + w[2]) << 16) + R;
        }
    }

    private static void resolveY(HuntState s, int vy) {
        for (int[] w : HuntMap.WALLS) {
            if (!overlaps(s, w)) continue;
            s.y = vy > 0 ? (w[1] << 16) - R : ((w[1] + w[3]) << 16) + R;
        }
    }

    static boolean overlaps(HuntState s, int[] w) {
        return s.x + R > (w[0] << 16) && s.x - R < ((w[0] + w[2]) << 16)
                && s.y + R > (w[1] << 16) && s.y - R < ((w[1] + w[3]) << 16);
    }

    public static boolean insideWall(HuntState s) {
        for (int[] w : HuntMap.WALLS) if (overlaps(s, w)) return true;
        return false;
    }

    public static boolean inTagRange(HuntState hunter, HuntState hider) {
        long dx = hunter.x - hider.x, dy = hunter.y - hider.y;
        long r = (long) TAG_RANGE << 16;
        return dx * dx + dy * dy <= r * r;
    }
}
