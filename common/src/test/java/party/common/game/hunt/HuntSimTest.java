package party.common.game.hunt;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import party.common.game.race.Buttons;
import static org.junit.jupiter.api.Assertions.*;

class HuntSimTest {
    private static final int UP = Buttons.THROTTLE, DOWN = Buttons.BRAKE, LEFT = Buttons.LEFT, RIGHT = Buttons.RIGHT;

    private static long run(long seed, int steps) {
        SplittableRandom r = new SplittableRandom(seed);
        HuntState[] s = {new HuntState().set(480, 40, 16384), new HuntState().set(80, 460, 0), new HuntState().set(880, 40, 0)};
        long hash = 17;
        for (int t = 0; t < steps; t++) {
            for (int i = 0; i < s.length; i++) {
                HuntSim.step(s[i], r.nextInt(32), i == 0, false);
                hash = hash * 31 + s[i].x;
                hash = hash * 31 + s[i].y;
                hash = hash * 31 + s[i].heading;
            }
        }
        return hash;
    }

    @Test void deterministic() {
        assertEquals(run(42, 3000), run(42, 3000));
        assertNotEquals(run(42, 3000), run(43, 3000));
    }

    @Test void randomWalksNeverEnterWalls() {
        SplittableRandom r = new SplittableRandom(7);
        HuntState s = new HuntState().set(80, 460, 0);
        int buttons = 0;
        for (int t = 0; t < 20_000; t++) {
            if (t % 20 == 0) buttons = r.nextInt(16);
            HuntSim.step(s, buttons, t % 2 == 0, false);
            assertFalse(HuntSim.insideWall(s), "tick " + t);
            assertTrue(s.px() >= HuntSim.RADIUS && s.px() <= HuntMap.WIDTH - HuntSim.RADIUS);
            assertTrue(s.py() >= HuntSim.RADIUS && s.py() <= HuntMap.HEIGHT - HuntSim.RADIUS);
        }
    }

    @Test void wallStopsMovementFlush() {
        // wall {360,250,240,24}: walk north into its bottom face from below
        HuntState s = new HuntState().set(400, 200, 16384);
        for (int t = 0; t < 60; t++) HuntSim.step(s, UP, false, false);
        assertEquals((250 - HuntSim.RADIUS) << 16, s.y, "stops flush against the wall");
        assertEquals(400 << 16, s.x);
    }

    @Test void slidesAlongWallWhenMovingDiagonally() {
        HuntState s = new HuntState().set(400, 239, 16384);
        int x0 = s.x;
        for (int t = 0; t < 10; t++) HuntSim.step(s, UP | RIGHT, false, false);
        assertEquals((250 - HuntSim.RADIUS) << 16, s.y);
        assertTrue(s.x > x0, "keeps sliding east");
    }

    @Test void ghostsPassThroughWalls() {
        HuntState s = new HuntState().set(400, 200, 16384);
        s.ghost = true;
        for (int t = 0; t < 40; t++) HuntSim.step(s, UP, false, false);
        assertTrue(s.py() > 274, "floated through");
    }

    @Test void speedsAndFreeze() {
        HuntState h = new HuntState().set(100, 30, 0), d = new HuntState().set(100, 30, 0);
        HuntSim.step(h, RIGHT, true, false);
        HuntSim.step(d, RIGHT, false, false);
        assertEquals(HuntSim.HUNTER_SPEED, h.x - (100 << 16));
        assertEquals(HuntSim.HIDER_SPEED, d.x - (100 << 16));
        HuntState f = new HuntState().set(100, 30, 0);
        HuntSim.step(f, RIGHT, true, true);
        assertEquals(100 << 16, f.x, "frozen during the countdown");
    }

    @Test void headingTurnsAtLimitedRate() {
        HuntState s = new HuntState().set(100, 30, 0);
        HuntSim.step(s, LEFT, false, false);
        assertEquals(0xFFFF & -HuntSim.TURN_RATE, s.heading, "a half-turn tie goes clockwise, one step per tick");
        for (int i = 0; i < 10; i++) HuntSim.step(s, LEFT, false, false);
        assertEquals(32768, s.heading);
        HuntSim.step(s, DOWN, false, false);
        assertEquals(32768 + HuntSim.TURN_RATE, s.heading);
        assertEquals(0xFFFF & -HuntSim.TURN_RATE, HuntSim.turnToward(0, 49152, HuntSim.TURN_RATE));
    }

    @Test void tagRange() {
        HuntState a = new HuntState().set(100, 100, 0), b = new HuntState().set(126, 100, 0);
        assertTrue(HuntSim.inTagRange(a, b));
        b.set(127, 100, 0);
        assertFalse(HuntSim.inTagRange(a, b));
    }

    @Test void spawnsAreClear() {
        assertFalse(HuntSim.insideWall(new HuntState().set(HuntMap.HUNTER_SPAWN[0], HuntMap.HUNTER_SPAWN[1], 0)));
        for (int[] sp : HuntMap.HIDER_SPAWNS) assertFalse(HuntSim.insideWall(new HuntState().set(sp[0], sp[1], 0)));
    }
}
