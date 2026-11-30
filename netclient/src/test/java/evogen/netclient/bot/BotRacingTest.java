package evogen.netclient.bot;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import evogen.common.game.race.CarCollisions;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Offline race of one "human" (it never looks at other cars, like a player who does not avoid anyone) and five bots,
 * with the bots seeing the others {@link #VIEW_DELAY} ticks late, as they do over a real connection. Counts how often
 * the bots touch the human and each other, and how fast they are.
 */
class BotRacingTest {
    private static final int CARS = 6, VIEW_DELAY = 6, INPUT_DELAY = 1, LAPS = 2, CAP = 30 * 60 * 6;
    private static final double BINARY_TO_RAD = 2 * Math.PI / 65536.0;

    record Result(int humanTouches, int botTouches, double meanFinishSeconds, int unfinished) {}

    static Result race(Track base, long seed) {
        Track t = base.withLaps(LAPS);
        SplittableRandom r = new SplittableRandom(seed);
        CarState[] cars = new CarState[CARS];
        RaceDriver[] drivers = new RaceDriver[CARS];
        int[][] pending = new int[CARS][INPUT_DELAY];
        for (int i = 0; i < CARS; i++) {
            cars[i] = new CarState();
            cars[i].reset(t, i);
            drivers[i] = i == 0 ? new RaceDriver(t, 0, 1.0)
                    : new RaceDriver(t, r.nextDouble(-0.35, 0.35), r.nextDouble(0.92, 1.04));
            drivers[i].setDelay(INPUT_DELAY);
        }
        double[][][] history = new double[CAP + 1][CARS][4];
        double[] view = new double[4 * CARS];
        int humanTouches = 0, botTouches = 0, finishedAt[] = new int[CARS];
        boolean[] touching = new boolean[CARS];
        int tick = 0;
        while (tick < CAP) {
            for (int i = 0; i < CARS; i++) {
                CarState c = cars[i];
                history[tick][i][0] = c.x / 65536.0;
                history[tick][i][1] = c.y / 65536.0;
                history[tick][i][2] = c.heading * BINARY_TO_RAD;
                history[tick][i][3] = c.speed / 65536.0;
            }
            int[] wanted = new int[CARS];
            for (int i = 0; i < CARS; i++) {
                if (i == 0) { wanted[i] = drivers[i].drive(cars[i], view, 0, 0); continue; }
                int at = Math.max(0, tick - VIEW_DELAY), n = 0;
                for (int j = 0; j < CARS; j++) {
                    if (j == i || cars[j].finished) continue;
                    System.arraycopy(history[at][j], 0, view, 4 * n++, 4);
                }
                wanted[i] = drivers[i].drive(cars[i], view, n, Math.min(VIEW_DELAY, tick));
            }
            for (int i = 0; i < CARS; i++) {
                int b = pending[i][tick % INPUT_DELAY];
                pending[i][tick % INPUT_DELAY] = wanted[i];
                CarSim.step(cars[i], i == 0 ? wanted[i] : b, false, t);
                if (cars[i].finished && finishedAt[i] == 0) finishedAt[i] = tick;
            }
            int mask = CarCollisions.resolve(cars, t);
            for (int i = 0; i < CARS; i++) {
                boolean now = (mask >> i & 1) != 0;
                if (now && !touching[i]) {           // count contacts, not the ticks a contact lasts
                    if (i == 0) humanTouches++; else botTouches++;
                }
                touching[i] = now;
            }
            tick++;
            boolean done = true;
            for (CarState c : cars) done &= c.finished;
            if (done) break;
        }
        double sum = 0;
        int n = 0, unfinished = 0;
        for (int i = 1; i < CARS; i++) {
            if (finishedAt[i] > 0) { sum += finishedAt[i] / 30.0; n++; } else unfinished++;
        }
        return new Result(humanTouches, botTouches, n == 0 ? Double.NaN : sum / n, unfinished);
    }

    @Test void botsRaceCleanlyAroundAHuman() {
        int human = 0, bots = 0, unfinished = 0;
        double time = 0;
        int runs = 0;
        Track[] tracks = {Tracks.MONZA, Tracks.SPA, Tracks.HUNGARORING, Tracks.NEON_LOOP};
        for (Track tr : tracks) {
            for (long seed = 1; seed <= 3; seed++) {
                Result res = race(tr, seed);
                human += res.humanTouches();
                bots += res.botTouches();
                unfinished += res.unfinished();
                time += res.meanFinishSeconds();
                runs++;
                System.out.printf("  %-12s seed %d: human touched %2d, bot-bot touched %2d, bots finish %.1f s%s%n", tr.name, seed,
                        res.humanTouches(), res.botTouches(), res.meanFinishSeconds(), res.unfinished() > 0 ? " (" + res.unfinished() + " unfinished)" : "");
            }
        }
        System.out.printf("  TOTAL human touches %d, bot touches %d, mean finish %.1f s, unfinished %d%n", human, bots, time / runs, unfinished);
        // before the driver looked ahead: human 857, bots 4063, mean finish 99.7 s over the same 12 races
        assertEquals(0, unfinished, "every bot finishes");
        assertTrue(human <= 200, "bots touched the human " + human + " times");
        assertTrue(bots <= 800, "bots touched each other " + bots + " times");
        // 99.7 s until 2026-12-01; the engine power curve (CarSim.engine) made every car slower out of corners:
        // 103.1 s with trail braking (104.3 s without), human 42 / bot-bot 251 touches
        assertTrue(time / runs <= 103.1 * 1.03, "bots stay within 3 % of the pace: " + time / runs + " s");
    }

    /** Steering button changes per second of a lone bot, with the given delay between deciding and the car acting. */
    static double steerChangesPerSecond(Track base, int delay) {
        Track t = base.withLaps(2);
        RaceDriver d = new RaceDriver(t, 0.1, 1.0);
        d.setDelay(delay);
        CarState s = new CarState();
        s.reset(t, 0);
        int[] line = new int[delay];
        int last = 0, changes = 0, ticks = 0;
        while (!s.finished && ticks < CAP) {
            int wanted = d.drive(s, new double[0], 0, 0);
            int b = line[ticks % delay];
            line[ticks % delay] = wanted;
            int steer = b & (evogen.common.game.race.Buttons.LEFT | evogen.common.game.race.Buttons.RIGHT);
            if (steer != last) changes++;
            last = steer;
            CarSim.step(s, b, false, t);
            ticks++;
        }
        return changes / (ticks / 30.0);
    }

    @Test void aLoneBotDoesNotWiggle() {
        for (Track tr : new Track[] {Tracks.MONZA, Tracks.SPA, Tracks.HUNGARORING}) {
            double one = steerChangesPerSecond(tr, 1), two = steerChangesPerSecond(tr, 2);
            System.out.printf("  WIGGLE %-12s delay1 %.2f  delay2 %.2f steering changes per second%n", tr.name, one, two);
            // before the dead band and delay compensation: 4.3 to 7.3 changes a second
            assertTrue(one <= 4.0 && two <= 4.0, tr.name + " steering changes per second " + one + " / " + two);
        }
    }
}
