package evogen.netclient.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.PitLane;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.game.race.Tyres;
import org.junit.jupiter.api.Test;

/**
 * The tyre rule on Monza, one car alone: a medium race (25 % of a Grand Prix) is faster with a stop than without, a
 * short one (10 %) needs no stop. Laps are the server's --length laps (fewest covering the share).
 */
class TyreStrategyTest {
    record Run(int ticks, int stops, boolean finished) {}

    static int lapsFor(Track base, int pct) {
        long target = Tyres.GP_PX * pct / 100, lap = base.lapPx();
        return (int) Math.max(2, (target + lap - 1) / lap);
    }

    static Run race(int pct, boolean mayBox) {
        Track t = Tracks.MONZA.withLaps(lapsFor(Tracks.MONZA, pct)).withTyres(true);
        CarState s = new CarState();
        s.reset(t, 0);
        RaceDriver d = new RaceDriver(t, 0, 1.0);
        int ticks = 0, stops = 0, cap = (int) (t.raceDistancePx() * 4 / (CarSim.MAX_SPEED >> 16)) + 30 * 120;
        boolean inStop = false;
        while (!s.finished && ticks < cap) {
            int b = d.drive(s, new double[0], 0, 0);
            if (!mayBox) b &= ~Buttons.PIT;
            CarSim.step(s, b, false, t);
            if (s.pitStop > 0 && !inStop) stops++;
            inStop = s.pitStop > 0;
            ticks++;
        }
        return new Run(ticks, stops, s.finished);
    }

    @Test
    void aMediumRaceIsFasterWithAStop() {
        Run stop = race(25, true), stay = race(25, false);
        System.out.printf("  medium: one stop %.1f s (%d stops), no stop %.1f s%n", stop.ticks / 30.0, stop.stops, stay.ticks / 30.0);
        assertTrue(stop.finished && stay.finished, "both finish");
        assertTrue(stop.stops >= 1, "the bot boxes");
        assertTrue(stop.ticks < stay.ticks, "the stop pays off: " + stop.ticks + " vs " + stay.ticks);
    }

    @Test
    void aShortRaceNeedsNoStop() {
        Run r = race(10, true);
        System.out.printf("  short: %.1f s, %d stops%n", r.ticks / 30.0, r.stops);
        assertTrue(r.finished);
        assertEquals(0, r.stops, "softs last a short race");
    }

    @Test
    void aStopTakesTheCrewTime() {
        assertEquals(75, PitLane.STOP_TICKS);
    }
}
