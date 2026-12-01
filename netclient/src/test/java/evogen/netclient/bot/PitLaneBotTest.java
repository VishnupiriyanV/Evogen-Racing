package evogen.netclient.bot;

import static org.junit.jupiter.api.Assertions.assertTrue;

import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import org.junit.jupiter.api.Test;

/** Qualifying from the garages: a bot turns out of its garage, follows the pit lane past the wall and sets a lap. */
class PitLaneBotTest {
    private static final int CAP = 30 * 240;

    @Test
    void botsLeaveEveryGarageThroughThePitExit() {
        for (Track base : Tracks.ALL) {
            Track t = base.withPaddock().withLaps(1);
            if (!t.hasPaddock()) continue;
            for (int slot : new int[] {0, Tracks.GRID_SLOTS / 2, Tracks.GRID_SLOTS - 1}) {
                CarState s = new CarState();
                s.reset(t, slot);
                RaceDriver d = new RaceDriver(t, 0, 1.0);
                int ticks = 0;
                while (!s.finished && ticks++ < CAP) CarSim.step(s, d.drive(s, new double[0], 0, 0), false, t);
                assertTrue(s.finished, t.name + ": the bot from slot " + slot + " never finished its lap");
            }
        }
    }
}
