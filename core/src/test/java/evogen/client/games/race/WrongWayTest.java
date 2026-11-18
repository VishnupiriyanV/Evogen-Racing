package evogen.client.games.race;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import evogen.common.game.race.CarSim;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import org.junit.jupiter.api.Test;

class WrongWayTest {
    private static final int HALF_TURN = 32768, FAST = CarSim.MAX_SPEED;

    private static final Track[] TRACKS = {Tracks.NEON_LOOP, Tracks.MONZA, Tracks.SPA, Tracks.SILVERSTONE, Tracks.SPIELBERG,
            Tracks.HUNGARORING, Tracks.BARCELONA, Tracks.MELBOURNE, Tracks.AUSTIN};

    /** Proves the centreline order is the race direction: the start slot faces the way the track goes. */
    @Test
    void startPoseIsRightWayAndReversedIsWrongWay() {
        for (Track t : TRACKS) {
            int x = t.startX[0], y = t.startY[0], h = t.startHeadingOf(0);
            assertFalse(WrongWay.isAgainst(t, x, y, h, FAST), t.name + " facing forward");
            assertTrue(WrongWay.isAgainst(t, x, y, h + HALF_TURN, FAST), t.name + " facing backward");
        }
    }

    @Test
    void reversingTowardsTheRightWayIsNotWrong() {
        Track t = Tracks.MONZA;
        int x = t.startX[0], y = t.startY[0], h = t.startHeadingOf(0);
        assertFalse(WrongWay.isAgainst(t, x, y, h + HALF_TURN, -FAST));
        assertTrue(WrongWay.isAgainst(t, x, y, h, -FAST));
    }

    @Test
    void parkedOrCrawlingCarIsNeverWrongWay() {
        Track t = Tracks.MONZA;
        int x = t.startX[0], y = t.startY[0], h = t.startHeadingOf(0);
        assertFalse(WrongWay.isAgainst(t, x, y, h + HALF_TURN, 0));
        assertFalse(WrongWay.isAgainst(t, x, y, h + HALF_TURN, WrongWay.MIN_SPEED - 1));
    }

    @Test
    void offTheRoadIsNeverWrongWay() {
        assertFalse(WrongWay.isAgainst(Tracks.MONZA, -5000, -5000, 0, FAST));
    }

    @Test
    void bannerNeedsAFullSecondAndAShortSpinResetsIt() {
        WrongWay w = new WrongWay();
        for (int i = 0; i < 20; i++) assertFalse(w.update(0.04f, true));
        assertFalse(w.update(0.04f, false));
        for (int i = 0; i < 20; i++) assertFalse(w.update(0.04f, true));
        boolean shown = false;
        for (int i = 0; i < 10; i++) shown = w.update(0.04f, true);
        assertTrue(shown);
        assertFalse(w.update(0.04f, false));
    }
}
