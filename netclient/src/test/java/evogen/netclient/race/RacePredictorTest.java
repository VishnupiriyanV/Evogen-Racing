package evogen.netclient.race;

import java.util.ArrayDeque;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.Slipstream;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import static org.junit.jupiter.api.Assertions.*;

class RacePredictorTest {
    private final Track track = Tracks.NEON_LOOP;

    private static int randomButtons(SplittableRandom r) {
        int b = Buttons.THROTTLE;
        int s = r.nextInt(10);
        if (s < 3) b |= Buttons.LEFT; else if (s < 6) b |= Buttons.RIGHT;
        return b;
    }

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
            if (t == 150) b = (lastButtons & Buttons.LEFT) != 0 ? Buttons.BRAKE | Buttons.RIGHT : Buttons.BRAKE | Buttons.LEFT;
            int seq = p.predict(b, true);
            if (t == 150) {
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

    /**
     * Slipstream is decided on the server from where the leader really is; the client guesses it from
     * the leader it sees (one round trip plus the interpolation delay in the past). Measures the extra
     * correction that costs, against a client that ignores tow altogether.
     */
    @Test void towPredictedFromDelayedRemotesNeedsOnlySmallCorrections() {
        float[] withTow = towRun(true), without = towRun(false);
        System.out.printf("  slipstream: predicting tow max %.2f px, total %.1f px, %d corrected snapshots;"
                + " ignoring it max %.2f px, total %.1f px, %d corrected%n",
                withTow[0], withTow[1], (int) withTow[2], without[0], without[1], (int) without[2]);
        assertTrue(withTow[1] < without[1], "predicting the tow must beat ignoring it");
        assertTrue(withTow[0] < 8, "corrections stay small: " + withTow[0]);
    }

    private static float[] towRun(boolean predictTow) {
        final int lag = 4, interp = 3, ticks = 150;
        Track t = Tracks.MONZA;
        RacePredictor p = new RacePredictor(t, 2);
        CarState follower = new CarState(), leader = new CarState();
        follower.reset(t, 2);
        leader.reset(t, 0);
        CarState[] leaderAt = new CarState[ticks + 1];
        leaderAt[0] = new CarState();
        leaderAt[0].copyFrom(leader);
        int[] seqs = new int[ticks];
        int[] lx = new int[1], ly = new int[1], lh = new int[1], ls = new int[1];
        float total = 0;
        int corrected = 0;
        for (int c = 0; c < ticks; c++) {
            CarState seen = leaderAt[Math.max(0, c - lag - interp)];
            lx[0] = seen.x;
            ly[0] = seen.y;
            lh[0] = seen.heading;
            ls[0] = seen.speed;
            p.setTowCars(lx, ly, lh, ls, predictTow ? 1 : 0, lag + interp);
            seqs[c] = p.predict(Buttons.THROTTLE, true);
            if (c >= lag) {
                int k = c - lag;
                int tow = Slipstream.towFactor(follower, new CarState[] {follower, leader});
                CarSim.step(follower, Buttons.THROTTLE, false, t, false, tow);
                CarSim.step(leader, Buttons.THROTTLE, false, t, false, Slipstream.NONE);
                leaderAt[k + 1] = new CarState();
                leaderAt[k + 1].copyFrom(leader);
                p.reconcile(follower, seqs[k]);
                total += p.lastCorrectionPx;
                if (p.lastCorrectionPx > 0) corrected++;
            }
        }
        assertTrue(p.towedTicks > 0 || !predictTow, "the follower was towed");
        return new float[] {p.maxCorrectionPx, total, corrected};
    }
}
