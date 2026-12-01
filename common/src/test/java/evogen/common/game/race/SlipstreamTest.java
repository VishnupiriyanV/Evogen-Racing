package evogen.common.game.race;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SlipstreamTest {
    private static final int EAST = 0;
    private static final int DEG = 65536 / 360;

    private static CarState car(int x, int y, int heading) {
        CarState s = new CarState();
        s.x = x << 16;
        s.y = y << 16;
        s.heading = heading & 0xFFFF;
        return s;
    }

    private static boolean wake(CarState me, CarState leader) {
        return Slipstream.towFactor(me, new CarState[] {me, leader}) == Slipstream.TOW;
    }

    @Test void directlyBehindWithinRangeGetsTow() {
        CarState leader = car(500, 300, EAST);
        assertTrue(wake(car(450, 300, EAST), leader), "50 px behind");
        int r = Slipstream.RANGE_PX;   // 220 px (46 m) at real scale
        assertTrue(wake(car(500 - r + 1, 300, EAST), leader), "just inside the range");
        assertTrue(wake(car(500 - r, 300, EAST), leader), "exactly at the range");
        assertFalse(wake(car(500 - r - 1, 300, EAST), leader), "one px past the range is out");
        assertFalse(wake(car(550, 300, EAST), leader), "in front gets nothing");
        assertFalse(wake(car(500, 300, EAST), leader), "same spot is not behind");
    }

    @Test void wakeIsNarrowAndNeedsTheSameHeading() {
        CarState leader = car(500, 300, EAST);
        assertTrue(wake(car(450, 314, EAST), leader), "14 px to the side");
        assertFalse(wake(car(450, 315, EAST), leader), "15 px to the side");
        assertTrue(wake(car(450, 300, 7 * DEG), leader), "7 degrees off");
        assertTrue(wake(car(450, 300, -7 * DEG), leader), "-7 degrees off");
        assertFalse(wake(car(450, 300, 9 * DEG), leader), "9 degrees off");
        assertFalse(wake(car(450, 300, 32768), leader), "facing the other way");
    }

    @Test void wakeFollowsTheLeadersHeadingAcrossTheWrap() {
        int north = 16384, almostEast = 65536 - 3 * DEG;
        assertTrue(wake(car(300, 240, north), car(300, 300, north)), "behind a car going north (y-up)");
        assertFalse(wake(car(300, 360, north), car(300, 300, north)), "ahead of it");
        assertTrue(wake(car(450, 300, 2 * DEG), car(500, 300, almostEast)), "headings 5 degrees apart across 0");
    }

    @Test void finishedCarsNeitherGiveNorTakeTow() {
        CarState leader = car(500, 300, EAST), me = car(450, 300, EAST);
        leader.finished = true;
        assertFalse(wake(me, leader));
        leader.finished = false;
        me.finished = true;
        assertFalse(wake(me, leader));
        assertEquals(Slipstream.NONE, Slipstream.towFactor(null, new CarState[] {leader}));
    }

    @Test void arrayOverloadAgreesWithStates() {
        CarState leader = car(500, 300, EAST), me = car(450, 305, 3 * DEG);
        int f = Slipstream.towFactor(me, new int[] {leader.x}, new int[] {leader.y}, new int[] {leader.heading}, 1);
        assertEquals(Slipstream.towFactor(me, new CarState[] {me, leader}), f);
        assertEquals(Slipstream.TOW, f);
        assertEquals(Slipstream.NONE, Slipstream.towFactor(me, new int[0], new int[0], new int[0], 0));
    }

    @Test void towRaisesTopSpeedBySixPercent() {
        Track t = Tracks.MONZA;
        CarState free = new CarState(), towed = new CarState();
        free.reset(t, 0);
        towed.reset(t, 0);
        for (int i = 0; i < 90; i++) {
            CarSim.step(free, Buttons.THROTTLE, false, t, false, Slipstream.NONE);
            CarSim.step(towed, Buttons.THROTTLE, false, t, false, Slipstream.TOW);
        }
        assertEquals(CarSim.MAX_SPEED, free.speed);
        assertEquals((int) (((long) CarSim.MAX_SPEED * Slipstream.TOW) >> 16), towed.speed);
        assertTrue(towed.speed > CarSim.MAX_SPEED * 105L / 100 && towed.speed < CarSim.MAX_SPEED * 107L / 100);
    }

    @Test void oldOverloadsAreUnchanged() {
        int[] in = CarSimTest.inputs(42, 600);
        CarState a = new CarState(), b = new CarState();
        a.reset(Tracks.NEON_LOOP, 0);
        b.reset(Tracks.NEON_LOOP, 0);
        for (int x : in) {
            CarSim.step(a, x, false, Tracks.NEON_LOOP);
            CarSim.step(b, x, false, Tracks.NEON_LOOP, false, Slipstream.NONE);
        }
        assertEquals(CarSimTest.EXPECTED_HASH_600, a.hash());
        assertTrue(a.sameAs(b));
    }

    @Test void sourceIsIntegerOnly() throws Exception {
        String src = Files.readString(Path.of("src/main/java/evogen/common/game/race/Slipstream.java"));
        for (String line : src.split("\n")) {
            String code = line.strip();
            if (code.startsWith("*") || code.startsWith("/")) continue;
            assertFalse(code.matches(".*\\b(float|double|Float|Double)\\b.*"), line);
            assertFalse(code.contains("Math.sqrt") || code.contains("Math.atan2") || code.contains("Math.sin")
                    || code.contains("Math.cos"), line);
        }
    }
}
