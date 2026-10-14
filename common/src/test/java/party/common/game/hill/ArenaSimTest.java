package party.common.game.hill;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import party.common.game.race.Buttons;
import static org.junit.jupiter.api.Assertions.*;

class ArenaSimTest {
    private static final int CX = ArenaSim.ARENA_X << 16, CY = ArenaSim.ARENA_Y << 16;

    private static DiscState at(int px, int py) {
        DiscState d = new DiscState();
        d.x = px << 16;
        d.y = py << 16;
        return d;
    }

    /** Four discs, random buttons (dashes included), collisions every tick. */
    private static long run(long seed, int ticks) {
        DiscState[] discs = new DiscState[4];
        for (int s = 0; s < 4; s++) {
            discs[s] = new DiscState();
            ArenaSim.reset(discs[s], s);
        }
        SplittableRandom r = new SplittableRandom(seed);
        long h = 17;
        for (int t = 0; t < ticks; t++) {
            for (DiscState d : discs) {
                int b = r.nextInt(32);
                ArenaSim.stepPlayer(d, b, false);
            }
            ArenaSim.resolveCollisions(discs);
            for (DiscState d : discs) {
                h = h * 31 + d.x;
                h = h * 31 + d.y;
                h = h * 31 + d.vx;
                h = h * 31 + d.vy;
                h = h * 31 + d.dashCooldown * 7L + d.dashTicksLeft * 3L + d.respawnTicks;
            }
        }
        return h;
    }

    @Test void sameInputsSameHash() {
        assertEquals(run(42, 3000), run(42, 3000));
        assertNotEquals(run(42, 3000), run(43, 3000));
    }

    @Test void thrustIsCappedByFriction() {
        // start at the left edge so 40 ticks (long enough to reach terminal speed) stay on the arena
        DiscState d = at(ArenaSim.ARENA_X - 200, 260);
        for (int i = 0; i < 40; i++) ArenaSim.stepPlayer(d, Buttons.RIGHT, false);
        // terminal speed of thrust 0.55 with friction 0.12 is about 4.0 px/tick (4.6 before friction)
        assertTrue(d.vx > (3 << 16) && d.vx < ArenaSim.MAX_SPEED, "vx " + d.vx / 65536.0);
        assertEquals(0, d.vy);
    }

    @Test void diagonalIsNotFaster() {
        DiscState a = at(480, 260), b = at(480, 260);
        for (int i = 0; i < 20; i++) {
            ArenaSim.stepPlayer(a, Buttons.RIGHT, false);
            ArenaSim.stepPlayer(b, Buttons.RIGHT | Buttons.THROTTLE, false);
        }
        long sa = (long) a.vx * a.vx, sb = (long) b.vx * b.vx + (long) b.vy * b.vy;
        assertEquals(1.0, Math.sqrt((double) sb / sa), 0.01);
    }

    @Test void dashBurstsThenCoolsDown() {
        DiscState d = at(400, 260);
        int res = ArenaSim.stepPlayer(d, Buttons.RIGHT | Buttons.ACTION, false);
        assertEquals(ArenaSim.STEP_DASHED, res);
        assertEquals(ArenaSim.DASH_SPEED, d.vx);
        for (int i = 1; i < ArenaSim.DASH_TICKS; i++) {
            assertTrue(d.dashing());
            assertEquals(0, ArenaSim.stepPlayer(d, Buttons.RIGHT | Buttons.ACTION, false), "no second dash during cooldown");
        }
        // DASH_TICKS at DASH_SPEED, no friction while dashing
        assertEquals(400 + ArenaSim.DASH_TICKS * (ArenaSim.DASH_SPEED >> 16), d.x >> 16);
        ArenaSim.stepPlayer(d, 0, false);
        assertFalse(d.dashing());
        for (int i = 0; i < ArenaSim.DASH_COOLDOWN_TICKS; i++) ArenaSim.stepPlayer(d, 0, false);
        assertEquals(0, d.dashCooldown);
        // no direction held: no dash
        assertEquals(0, ArenaSim.stepPlayer(d, Buttons.ACTION, false) & ArenaSim.STEP_DASHED);
    }

    @Test void fallingOffRespawnsAfterOneSecond() {
        DiscState d = at(480 + ArenaSim.ARENA_RADIUS - 2, 260);
        d.vx = 5 << 16;
        d.spawnAngle = 64; // north
        int res = ArenaSim.stepPlayer(d, Buttons.RIGHT, false);
        assertEquals(ArenaSim.STEP_FELL, res & ArenaSim.STEP_FELL);
        assertTrue(d.respawning());
        int ticks = 1;
        while (ArenaSim.stepPlayer(d, Buttons.LEFT, false) != ArenaSim.STEP_RESPAWNED) ticks++;
        assertEquals(ArenaSim.RESPAWN_TICKS, ticks);
        assertEquals(480, Math.round((d.x - 0) / 65536.0));
        assertEquals(260 + ArenaSim.SPAWN_RADIUS, Math.round(d.y / 65536.0));
        assertEquals(0, d.vx);
    }

    @Test void frozenDoesNotMove() {
        DiscState d = at(480, 260);
        ArenaSim.stepPlayer(d, Buttons.RIGHT | Buttons.ACTION, true);
        assertEquals(480 << 16, d.x);
        assertFalse(d.dashing());
    }

    @Test void collisionPushesApartAndSwapsNormalVelocity() {
        DiscState a = at(470, 260), b = at(490, 260);
        a.vx = 3 << 16;
        DiscState[] discs = {a, b, null, null};
        int touched = ArenaSim.resolveCollisions(discs);
        assertEquals(0b11, touched);
        assertFalse(ArenaSim.overlaps(a.x, a.y, b.x, b.y));
        // equal push: the midpoint stays put
        assertEquals(480 << 16, (a.x + b.x) / 2, 2);
        assertEquals(0, a.vx, 1);
        assertEquals(3 << 16, b.vx, 1);
    }

    @Test void separatingDiscsKeepTheirVelocity() {
        DiscState a = at(470, 260), b = at(490, 260);
        a.vx = -(2 << 16);
        b.vx = 2 << 16;
        ArenaSim.resolveCollisions(new DiscState[] {a, b});
        assertEquals(-(2 << 16), a.vx);
        assertEquals(2 << 16, b.vx);
    }

    @Test void respawningDiscsDoNotCollide() {
        DiscState a = at(480, 260), b = at(485, 260);
        b.respawnTicks = 5;
        assertEquals(0, ArenaSim.resolveCollisions(new DiscState[] {a, b}));
    }

    @Test void shoveAddsSpeedAwayFromTheShover() {
        DiscState v = at(500, 260);
        ArenaSim.applyShove(v, 480 << 16, 260 << 16, 500 << 16, 260 << 16);
        assertEquals(ArenaSim.SHOVE_SPEED, v.vx, 1);
        assertEquals(0, v.vy);
        DiscState w = at(480, 300);
        ArenaSim.applyShove(w, 480 << 16, 260 << 16, 480 << 16, 280 << 16);
        assertEquals(ArenaSim.SHOVE_SPEED, w.vy, 1);
    }

    @Test void zoneShrinksLinearly() {
        assertEquals(ArenaSim.ZONE_START_RADIUS << 16, ArenaSim.zoneRadius(0));
        assertEquals(85 << 16, ArenaSim.zoneRadius(ArenaSim.ROUND_TICKS / 2));
        assertEquals(ArenaSim.ZONE_END_RADIUS << 16, ArenaSim.zoneRadius(ArenaSim.ROUND_TICKS));
        assertEquals(ArenaSim.ZONE_END_RADIUS << 16, ArenaSim.zoneRadius(ArenaSim.ROUND_TICKS + 100));
        DiscState d = at(480 + 100, 260);
        assertTrue(ArenaSim.inZone(d, ArenaSim.zoneRadius(0)));
        assertFalse(ArenaSim.inZone(d, ArenaSim.zoneRadius(ArenaSim.ROUND_TICKS)));
    }

    @Test void isqrtIsExactFloor() {
        SplittableRandom r = new SplittableRandom(3);
        for (int i = 0; i < 10_000; i++) {
            long v = r.nextLong(1L << 50);
            long s = ArenaSim.isqrt(v);
            assertTrue(s * s <= v && (s + 1) * (s + 1) > v, "v " + v);
        }
        assertEquals(0, ArenaSim.isqrt(0));
        assertEquals(1, ArenaSim.isqrt(3));
        assertEquals(2, ArenaSim.isqrt(4));
    }

    @Test void startPositionsAreOutsideTheZoneAndApart() {
        DiscState[] d = new DiscState[4];
        for (int s = 0; s < 4; s++) {
            d[s] = new DiscState();
            ArenaSim.reset(d[s], s);
            assertFalse(ArenaSim.inZone(d[s], ArenaSim.zoneRadius(0)));
            assertFalse(ArenaSim.outside(d[s].x, d[s].y));
        }
        assertEquals(0, ArenaSim.resolveCollisions(d));
        assertNotEquals(CX, d[0].x);
        assertNotEquals(CY, d[0].y);
    }
}
