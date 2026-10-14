package party.common.game.hunt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VisibilityTest {
    private static final int[][] NONE = {};
    private static final int EAST = 0, NORTH = 16384;

    @Test void seesInFrontWithinRange() {
        assertTrue(Visibility.hunterSees(100, 100, EAST, 300, 100, NONE));
        assertTrue(Visibility.hunterSees(100, 100, EAST, 300, 200, NONE), "26.6 deg off-axis is inside the 35 deg half-cone");
    }

    @Test void notBehindNorOutsideTheCone() {
        assertFalse(Visibility.hunterSees(100, 100, EAST, 0, 100, NONE));
        assertFalse(Visibility.hunterSees(100, 100, EAST, 200, 250, NONE), "56 deg off-axis");
        assertTrue(Visibility.hunterSees(100, 100, NORTH, 100, 300, NONE));
    }

    @Test void rangeIsLimited() {
        assertFalse(Visibility.hunterSees(0, 0, EAST, 261, 0, NONE));
        assertTrue(Visibility.hunterSees(0, 0, EAST, 260, 0, NONE));
        assertFalse(Visibility.hiderSees(0, 0, 201, 0, NONE));
        assertTrue(Visibility.hiderSees(0, 0, 0, 200, NONE), "hiders see all around");
    }

    @Test void wallsBlockTheLine() {
        int[][] wall = {{200, 50, 20, 100}};
        assertFalse(Visibility.hunterSees(100, 100, EAST, 300, 100, wall));
        assertTrue(Visibility.hunterSees(100, 100, EAST, 300, 170, new int[][] {{200, 50, 20, 50}}), "passes above the wall");
        assertFalse(Visibility.clear(0, 0, 50, 50, new int[][] {{25, 25, 1, 1}}), "touching counts");
    }

    @Test void realMapBlocksSomething() {
        // hunter spawn looking north, a hider behind the central wall
        assertFalse(Visibility.hunterSees(480, 40, NORTH, 480, 290, HuntMap.WALLS));
    }
}
