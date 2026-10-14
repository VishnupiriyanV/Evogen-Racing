package party.server.replay;

import org.junit.jupiter.api.Test;
import party.common.game.hill.DiscState;
import static org.junit.jupiter.api.Assertions.*;

class WorldHistoryTest {
    @Test void keepsTheLast32Ticks() {
        WorldHistory h = new WorldHistory(4);
        DiscState[] discs = {new DiscState(), null, new DiscState(), new DiscState()};
        discs[3].respawnTicks = 4;
        for (int t = 100; t < 150; t++) {
            discs[0].x = t << 16;
            discs[0].y = -t;
            h.record(t, discs);
        }
        assertTrue(h.has(149));
        assertTrue(h.has(149 - WorldHistory.SIZE + 1));
        assertFalse(h.has(149 - WorldHistory.SIZE));
        assertFalse(h.has(150));
        assertEquals(140 << 16, h.x(140, 0));
        assertEquals(-140, h.y(140, 0));
        assertTrue(h.active(140, 0));
        assertFalse(h.active(140, 1), "empty seat");
        assertFalse(h.active(140, 3), "respawning disc is off the arena");
        assertFalse(h.active(100, 0), "overwritten tick");
    }

    @Test void rewindIsRttPlusInterpolationDelayInTicks() {
        assertEquals(3, WorldHistory.rewindTicks(0, 3));
        assertEquals(4, WorldHistory.rewindTicks(20_000, 3));   // 20 ms rounds up from 0.6 tick
        assertEquals(6, WorldHistory.rewindTicks(100_000, 3));
        assertEquals(WorldHistory.MAX_REWIND_TICKS, WorldHistory.rewindTicks(5_000_000, 3));
    }
}
