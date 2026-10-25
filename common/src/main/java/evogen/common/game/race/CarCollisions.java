package evogen.common.game.race;

public final class CarCollisions {
    public static final int RADIUS = 11;
    private static final long MIN_DIST = (2L * RADIUS) << 16;
    // a contact usually lasts a few ticks, so the per-tick loss must be small: 1/16
    private static final int SPEED_KEEP_NUM = 15, SPEED_KEEP_DEN = 16;

    private CarCollisions() {}

    public static int resolve(CarState[] cars, Track t) {
        int touched = 0;
        for (int i = 0; i < cars.length; i++) {
            for (int j = i + 1; j < cars.length; j++) {
                CarState a = cars[i], b = cars[j];
                if (a == null || b == null) continue;
                // the pit lane is single file past the stalls: cars in it are ghosts (E-GAME-4)
                if (t.pitXs.length > 0 && (t.inPitLane(a.x >> 16, a.y >> 16) || t.inPitLane(b.x >> 16, b.y >> 16))) continue;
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
