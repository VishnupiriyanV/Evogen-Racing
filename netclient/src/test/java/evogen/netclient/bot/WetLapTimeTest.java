package evogen.netclient.bot;

import org.junit.jupiter.api.Test;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import static org.junit.jupiter.api.Assertions.*;

/** Acceptance: the bot driver is about 8 % slower in the wet. */
class WetLapTimeTest {
    private static final int LAPS = 2, CAP = 30 * 60 * 10;

    static int raceTicks(Track t) {
        RaceDriver d = new RaceDriver(t, 0, 1.0);
        CarState s = new CarState();
        s.reset(t, 0);
        int ticks = 0;
        while (!s.finished && ticks < CAP) {
            CarSim.step(s, d.drive(s, new double[0], 0, 0), false, t);
            ticks++;
        }
        assertTrue(s.finished, t.name + (t.wet() ? " wet" : " dry") + " finishes");
        return ticks;
    }

    @Test void wetRacesAreAboutEightPercentSlower() {
        double sum = 0;
        int n = 0;
        for (Track base : Tracks.ALL) {
            Track dry = base.withLaps(LAPS), wet = dry.withWeather(Track.WET);
            int a = raceTicks(dry), b = raceTicks(wet);
            double ratio = b / (double) a;
            System.out.printf("  %-12s dry %.1f s, wet %.1f s (+%.1f %%)%n", base.name, a / 30.0, b / 30.0, (ratio - 1) * 100);
            assertTrue(ratio > 1.0, base.name + " is slower in the wet");
            sum += ratio;
            n++;
        }
        double mean = sum / n;
        System.out.printf("  mean +%.1f %%%n", (mean - 1) * 100);
        // 8 % until 2026-12-01; with combined grip (CarSim.combined) the slower corner exits cost more: 11 %
        assertEquals(1.11, mean, 0.03, "about 11 % slower on average");
    }
}
