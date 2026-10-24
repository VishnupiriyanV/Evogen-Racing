package evogen.netclient.bot;

import org.junit.jupiter.api.Test;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import static org.junit.jupiter.api.Assertions.*;

/** E-GAME-4 acceptance: over a 5-lap race the bot driver is faster stopping once than never. */
class TyreStrategyTest {
    private static final int LAPS = 5, CAP_TICKS = 30 * 60 * 20;

    static final class Result {
        int ticks = -1, stops, maxWear;
        boolean finished;
    }

    static Result race(Track t, int pitLap) {
        RaceDriver d = new RaceDriver(t, 0, 1.0);
        d.planPitStop(pitLap);
        CarState s = new CarState();
        s.reset(t, 0);
        Result r = new Result();
        int ticks = 0;
        while (!s.finished && ticks < CAP_TICKS) {
            int wearBefore = s.tyreWear;
            CarSim.step(s, d.drive(s, new double[0], 0), false, t);
            if (wearBefore > 0 && s.tyreWear == 0) r.stops++;
            r.maxWear = Math.max(r.maxWear, s.tyreWear);
            ticks++;
        }
        r.finished = s.finished;
        r.ticks = ticks;
        return r;
    }

    @Test void oneStopBeatsNoStopOverFiveLaps() {
        for (Track base : new Track[] {Tracks.HUNGARORING, Tracks.MONZA}) {
            Track t = base.withLaps(LAPS).withTyres();
            Result none = race(t, -1), one = race(t, 2);
            System.out.printf("  %s %d laps: 0-stop %.1f s (max wear %d %%), 1-stop %.1f s (%d stop)%n", t.name, LAPS,
                    none.ticks / 30.0, none.maxWear * 100 / CarSim.WEAR_MAX, one.ticks / 30.0, one.stops);
            assertTrue(none.finished && one.finished, t.name + ": both finish");
            assertEquals(0, none.stops);
            assertEquals(1, one.stops, t.name + ": the pit stop was served");
            assertTrue(one.ticks < none.ticks, t.name + ": 1-stop " + one.ticks + " vs 0-stop " + none.ticks + " ticks");
        }
    }
}
