package party.netclient.race;

import java.util.ArrayDeque;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import party.common.game.race.Buttons;
import party.common.game.race.CarSim;
import party.common.game.race.CarState;
import party.common.game.race.Track;
import party.common.game.race.Tracks;
import static org.junit.jupiter.api.Assertions.*;

class RacePredictorTest {
    private final Track track = Tracks.NEON_LOOP;

    private static int randomButtons(SplittableRandom r) {
        int b = Buttons.THROTTLE;
        int s = r.nextInt(10);
        if (s < 3) b |= Buttons.LEFT; else if (s < 6) b |= Buttons.RIGHT;
        return b;
    }

    /** The server applies each input LAG ticks after the client predicted it. */
    @Test void perfectNetworkNeedsNoCorrection() {
        final int lag = 5;
        RacePredictor p = new RacePredictor(track, 0);
        CarState server = new CarState();
        server.reset(track, 0);
        ArrayDeque<int[]> inFlight = new ArrayDeque<>();
        SplittableRandom r = new SplittableRandom(1);
        int lastProcessed = 0xFFFF;
        for (int t = 0; t < 600; t++) {
            int b = randomButtons(r);
            int seq = p.predict(b, true);
            inFlight.add(new int[] {seq, b});
            if (inFlight.size() > lag) {
                int[] in = inFlight.poll();
                CarSim.step(server, in[1], false, track);
                lastProcessed = in[0];
                p.reconcile(server, lastProcessed);
                assertEquals(0f, p.lastCorrectionPx, 1e-6, "tick " + t);
            }
        }
        assertEquals(0f, p.maxCorrectionPx);
    }

    @Test void lostInputGivesSmallCorrectionThenConverges() {
        RacePredictor p = new RacePredictor(track, 0);
        CarState server = new CarState();
        server.reset(track, 0);
        SplittableRandom r = new SplittableRandom(2);
        int lastButtons = 0;
        float worst = 0;
        for (int t = 0; t < 300; t++) {
            int b = randomButtons(r);
            // make the lost input differ from the one the server will repeat
            if (t == 150) b = (lastButtons & Buttons.LEFT) != 0 ? Buttons.BRAKE | Buttons.RIGHT : Buttons.BRAKE | Buttons.LEFT;
            int seq = p.predict(b, true);
            if (t == 150) {
                // the input never arrives: the server repeats the previous buttons
                CarSim.step(server, lastButtons, false, track);
            } else {
                CarSim.step(server, b, false, track);
                lastButtons = b;
                p.reconcile(server, seq);
                worst = Math.max(worst, p.lastCorrectionPx);
            }
        }
        assertTrue(worst > 0, "the lost input must cause some correction");
        assertTrue(worst < 10, "but a small one: " + worst);
        assertEquals(0f, p.lastCorrectionPx, 1e-6, "converged again");
    }

    @Test void countdownSendsZeros() {
        RacePredictor p = new RacePredictor(track, 1);
        CarState start = new CarState();
        start.copyFrom(p.predicted);
        p.predict(Buttons.THROTTLE, false);
        assertTrue(p.predicted.sameAs(start), "no movement without allowed input");
        int[] s = new int[3], b = new int[3];
        assertEquals(1, p.recentInputs(s, b));
        assertEquals(0, b[0]);
    }

    @Test void recentInputsAreNewestFirst() {
        RacePredictor p = new RacePredictor(track, 0);
        for (int i = 0; i < 5; i++) p.predict(i, true);
        int[] s = new int[3], b = new int[3];
        assertEquals(3, p.recentInputs(s, b));
        assertArrayEquals(new int[] {4, 3, 2}, s);
    }
}
