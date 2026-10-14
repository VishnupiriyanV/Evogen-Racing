package party.common.game.hill;

import party.common.game.race.Buttons;
import party.common.math.FixedTrig;

/**
 * King of the Hill shared simulation (docs/games/40 §2). Integer / Q16.16 only, no clocks, no
 * randomness: the server and the client predictor step a disc identically.
 *
 * <p>{@link #stepPlayer} is everything the client predicts (thrust, friction, dash, falling off,
 * respawning). {@link #resolveCollisions} and {@link #applyShove} are server-only: contact depends on
 * other players, so the client sees those effects as corrections.
 */
public final class ArenaSim {
    public static final int ARENA_X = 480, ARENA_Y = 260, ARENA_RADIUS = 230;
    public static final int ZONE_START_RADIUS = 120, ZONE_END_RADIUS = 50;
    public static final int DISC_RADIUS = 18;
    public static final int MAX_SPEED = 6 << 16;          // thrust stops adding speed above this
    public static final int HARD_MAX_SPEED = 16 << 16;    // nothing ever moves faster (shove + dash)
    public static final int THRUST = 36045;               // 0.55 px/tick^2: cruising about 4 px/tick
    public static final int FRICTION = 7864;              // 0.12 of the velocity per tick
    public static final int DASH_SPEED = 12 << 16;
    public static final int DASH_TICKS = 6;
    public static final int DASH_COOLDOWN_TICKS = 60;
    // ~13 px/tick carries a victim ~110 px against the friction: enough to knock someone off from the zone rim
    public static final int SHOVE_SPEED = 13 << 16;
    public static final int ROUND_TICKS = 1800;           // 60 s
    public static final int RESPAWN_TICKS = 30;           // 1 s off the arena
    public static final int FALL_PENALTY = 3;
    /** Respawn and start positions sit on this circle, outside the starting zone. */
    public static final int SPAWN_RADIUS = 170;
    /** Velocities smaller than this (Q16.16) snap to 0 so floor rounding cannot leave a creep. */
    private static final int REST = 64;
    /** 1/sqrt(2) in Q16.16: diagonal thrust is as strong as straight thrust. */
    private static final int DIAG = 46341;
    private static final long MAX_SPEED_SQ = (long) MAX_SPEED * MAX_SPEED;
    private static final long HARD_MAX_SQ = (long) HARD_MAX_SPEED * HARD_MAX_SPEED;
    private static final long ARENA_SQ = ((long) ARENA_RADIUS << 16) * ((long) ARENA_RADIUS << 16);
    private static final long CONTACT = (2L * DISC_RADIUS) << 16;

    /** stepPlayer result bits. */
    public static final int STEP_DASHED = 1, STEP_FELL = 1 << 1, STEP_RESPAWNED = 1 << 2;

    private ArenaSim() {}

    /** Start position of a seat: evenly spaced on the spawn circle, outside the zone. */
    public static void reset(DiscState d, int seat) {
        d.x = d.y = d.vx = d.vy = 0;
        d.dashCooldown = d.dashTicksLeft = d.respawnTicks = 0;
        d.score = 0;
        d.spawnAngle = (32 + seat * 64) & 0xFF;
        placeAtSpawn(d);
    }

    private static void placeAtSpawn(DiscState d) {
        int a = d.spawnAngle << 8;
        d.x = (ARENA_X << 16) + SPAWN_RADIUS * FixedTrig.cos(a);
        d.y = (ARENA_Y << 16) + SPAWN_RADIUS * FixedTrig.sin(a);
        d.vx = d.vy = 0;
    }

    /**
     * One tick of one disc. frozen = countdown or game over: the disc does not move. Returns
     * STEP_* bits so the server can react (penalty, lag-compensated shove, respawn effects).
     */
    public static int stepPlayer(DiscState d, int buttons, boolean frozen) {
        if (d.dashCooldown > 0) d.dashCooldown--;
        if (d.respawnTicks > 0) {
            d.respawnTicks--;
            if (d.respawnTicks > 0) return 0;
            placeAtSpawn(d);
            return STEP_RESPAWNED;
        }
        if (frozen) {
            d.vx = d.vy = 0;
            d.dashTicksLeft = 0;
            return 0;
        }
        int ix = ((buttons & Buttons.RIGHT) != 0 ? 1 : 0) - ((buttons & Buttons.LEFT) != 0 ? 1 : 0);
        int iy = ((buttons & Buttons.THROTTLE) != 0 ? 1 : 0) - ((buttons & Buttons.BRAKE) != 0 ? 1 : 0);
        boolean diag = ix != 0 && iy != 0;
        int result = 0;
        if (d.dashTicksLeft > 0) d.dashTicksLeft--;
        if ((buttons & Buttons.ACTION) != 0 && d.dashCooldown == 0 && (ix != 0 || iy != 0)) {
            int s = diag ? mul(DASH_SPEED, DIAG) : DASH_SPEED;
            d.vx = ix * s;
            d.vy = iy * s;
            d.dashTicksLeft = DASH_TICKS;
            d.dashCooldown = DASH_COOLDOWN_TICKS;
            result |= STEP_DASHED;
        } else if (d.dashTicksLeft == 0) {
            // a dash keeps its speed (no friction) until it ends; otherwise thrust and friction
            if ((long) d.vx * d.vx + (long) d.vy * d.vy < MAX_SPEED_SQ) {
                int t = diag ? mul(THRUST, DIAG) : THRUST;
                d.vx += ix * t;
                d.vy += iy * t;
            }
            d.vx = rest(d.vx - mul(d.vx, FRICTION));
            d.vy = rest(d.vy - mul(d.vy, FRICTION));
        }
        capSpeed(d);
        d.x += d.vx;
        d.y += d.vy;
        if (outside(d.x, d.y)) {
            d.respawnTicks = RESPAWN_TICKS;
            d.vx = d.vy = 0;
            d.dashTicksLeft = 0;
            result |= STEP_FELL;
        }
        return result;
    }

    /** True if the disc centre is past the arena edge. */
    public static boolean outside(int x, int y) {
        long dx = (long) x - ((long) ARENA_X << 16), dy = (long) y - ((long) ARENA_Y << 16);
        return dx * dx + dy * dy > ARENA_SQ;
    }

    /**
     * Server only. Overlapping discs (seat order, deterministic) are pushed apart equally along the
     * line between them and swap the normal components of their velocities (equal masses).
     * discs may contain nulls; respawning discs do not collide. Returns a bitmask of touched indices.
     */
    public static int resolveCollisions(DiscState[] discs) {
        int touched = 0;
        for (int i = 0; i < discs.length; i++) {
            for (int j = i + 1; j < discs.length; j++) {
                DiscState a = discs[i], b = discs[j];
                if (a == null || b == null || a.respawning() || b.respawning()) continue;
                long dx = (long) b.x - a.x, dy = (long) b.y - a.y;
                long d2 = dx * dx + dy * dy;
                if (d2 >= CONTACT * CONTACT) continue;
                long d = isqrt(d2);
                long nx, ny;
                if (d == 0) {
                    nx = 1 << 16;
                    ny = 0;
                } else {
                    nx = (dx << 16) / d;
                    ny = (dy << 16) / d;
                }
                long half = (CONTACT - d) / 2 + 1;
                int px = (int) ((nx * half) >> 16), py = (int) ((ny * half) >> 16);
                a.x -= px;
                a.y -= py;
                b.x += px;
                b.y += py;
                long van = ((long) a.vx * nx + (long) a.vy * ny) >> 16;
                long vbn = ((long) b.vx * nx + (long) b.vy * ny) >> 16;
                long closing = van - vbn;
                if (closing > 0) {
                    a.vx -= (int) ((closing * nx) >> 16);
                    a.vy -= (int) ((closing * ny) >> 16);
                    b.vx += (int) ((closing * nx) >> 16);
                    b.vy += (int) ((closing * ny) >> 16);
                }
                touched |= (1 << i) | (1 << j);
            }
        }
        return touched;
    }

    /** True if discs centred at (ax, ay) and (bx, by) overlap (Q16.16). */
    public static boolean overlaps(int ax, int ay, int bx, int by) {
        long dx = (long) bx - ax, dy = (long) by - ay;
        return dx * dx + dy * dy < CONTACT * CONTACT;
    }

    /**
     * Server only. The shove: the victim gets SHOVE_SPEED along the line from the shover (sx, sy)
     * to where the shover saw the victim (hx, hy).
     */
    public static void applyShove(DiscState victim, int sx, int sy, int hx, int hy) {
        long dx = (long) hx - sx, dy = (long) hy - sy;
        long d = isqrt(dx * dx + dy * dy);
        long nx = d == 0 ? 1 << 16 : (dx << 16) / d, ny = d == 0 ? 0 : (dy << 16) / d;
        victim.vx += (int) ((nx * SHOVE_SPEED) >> 16);
        victim.vy += (int) ((ny * SHOVE_SPEED) >> 16);
        capSpeed(victim);
    }

    /** Zone radius (Q16.16) after 'elapsed' ticks of the round: linear from start to end radius. */
    public static int zoneRadius(int elapsed) {
        int e = Math.max(0, Math.min(ROUND_TICKS, elapsed));
        long span = (long) (ZONE_START_RADIUS - ZONE_END_RADIUS) << 16;
        return (int) (((long) ZONE_START_RADIUS << 16) - span * e / ROUND_TICKS);
    }

    /** True if the disc centre is inside a zone of radius zoneR (Q16.16) and the disc is in play. */
    public static boolean inZone(DiscState d, int zoneR) {
        if (d.respawning()) return false;
        long dx = (long) d.x - ((long) ARENA_X << 16), dy = (long) d.y - ((long) ARENA_Y << 16);
        return dx * dx + dy * dy <= (long) zoneR * zoneR;
    }

    private static void capSpeed(DiscState d) {
        long s2 = (long) d.vx * d.vx + (long) d.vy * d.vy;
        if (s2 <= HARD_MAX_SQ) return;
        long s = isqrt(s2);
        d.vx = (int) ((long) d.vx * HARD_MAX_SPEED / s);
        d.vy = (int) ((long) d.vy * HARD_MAX_SPEED / s);
    }

    private static int rest(int v) {
        return v > -REST && v < REST ? 0 : v;
    }

    private static int mul(int a, int b) {
        return (int) (((long) a * b) >> 16);
    }

    /** floor(sqrt(v)) for v >= 0, integer Newton iteration. */
    public static long isqrt(long v) {
        if (v < 2) return Math.max(0, v);
        long x = 1L << ((64 - Long.numberOfLeadingZeros(v)) / 2 + 1);
        while (true) {
            long y = (x + v / x) >> 1;
            if (y >= x) return x;
            x = y;
        }
    }
}
