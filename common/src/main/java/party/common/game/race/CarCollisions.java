package party.common.game.race;

/**
 * Car-to-car contact, resolved by the server after every car has stepped. Cars are circles; when
 * two overlap they are pushed apart equally along the line between them and both lose a quarter of
 * their speed lose 1/16 per touching tick. Integer-only and in a fixed order, so it is deterministic.
 */
public final class CarCollisions {
    public static final int RADIUS = 11;                 // px
    private static final long MIN_DIST = (2L * RADIUS) << 16;
    // a contact usually lasts a few ticks, so the per-tick loss must be small: 1/16
    private static final int SPEED_KEEP_NUM = 15, SPEED_KEEP_DEN = 16;

    private CarCollisions() {}

    /** cars may contain nulls (empty or finished seats). Returns a bitmask of the cars that touched. */
    public static int resolve(CarState[] cars, Track t) {
        int touched = 0;
        for (int i = 0; i < cars.length; i++) {
            for (int j = i + 1; j < cars.length; j++) {
                CarState a = cars[i], b = cars[j];
                if (a == null || b == null) continue;
                long dx = (long) b.x - a.x, dy = (long) b.y - a.y;
                long d2 = dx * dx + dy * dy;
                if (d2 >= MIN_DIST * MIN_DIST) continue;
                long d = isqrt(d2);
                long nx, ny;
                if (d == 0) {
                    nx = 1 << 16;
                    ny = 0;
                    d = 1 << 16;
                } else {
                    nx = (dx << 16) / d;
                    ny = (dy << 16) / d;
                }
                long half = (MIN_DIST - d) / 2 + 1;
                int px = (int) ((nx * half) >> 16), py = (int) ((ny * half) >> 16);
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

    private static void clamp(CarState s, Track t) {
        s.x = Math.max(CarSim.MIN_X, Math.min((t.worldW - 8) << 16, s.x));
        s.y = Math.max(CarSim.MIN_Y, Math.min((t.worldH - 8) << 16, s.y));
    }

    /** floor(sqrt(v)) for v >= 0, integer Newton iteration. */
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
