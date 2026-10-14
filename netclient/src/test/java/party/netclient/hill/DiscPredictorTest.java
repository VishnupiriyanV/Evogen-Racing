package party.netclient.hill;

import java.util.ArrayDeque;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import party.common.game.hill.ArenaSim;
import party.common.game.hill.DiscState;
import party.common.game.hill.HillCodec;
import party.common.game.race.Buttons;
import static org.junit.jupiter.api.Assertions.*;

class DiscPredictorTest {
    /** Mostly toward the middle, with dashes, so the disc stays on the arena most of the time. */
    private static int randomButtons(SplittableRandom r, DiscState s) {
        int b = 0;
        int dx = ArenaSim.ARENA_X - (s.x >> 16), dy = ArenaSim.ARENA_Y - (s.y >> 16);
        if (r.nextInt(3) > 0) {
            if (dx > 10) b |= Buttons.RIGHT; else if (dx < -10) b |= Buttons.LEFT;
            if (dy > 10) b |= Buttons.THROTTLE; else if (dy < -10) b |= Buttons.BRAKE;
        } else {
            b = r.nextInt(16);
        }
        if (r.nextInt(20) == 0) b |= Buttons.ACTION;
        return b;
    }

    /** The server applies each input LAG ticks after the client predicted it, with no other discs. */
    @Test void sameInputsOnTheServerNeedNoCorrection() {
        final int lag = 5;
        DiscPredictor p = new DiscPredictor(2);
        DiscState server = new DiscState();
        ArenaSim.reset(server, 2);
        ArrayDeque<int[]> inFlight = new ArrayDeque<>();
        SplittableRandom r = new SplittableRandom(1);
        int dashes = 0;
        for (int t = 0; t < 900; t++) {
            int b = randomButtons(r, p.predicted);
            int seq = p.predict(b, true);
            inFlight.add(new int[] {seq, b});
            if (inFlight.size() > lag) {
                int[] in = inFlight.poll();
                if ((ArenaSim.stepPlayer(server, in[1], false) & ArenaSim.STEP_DASHED) != 0) dashes++;
                p.reconcile(server, in[0]);
                assertEquals(0f, p.lastCorrectionPx, 1e-6, "tick " + t);
            }
        }
        assertTrue(dashes > 5, "the run should include dashes, had " + dashes);
        assertEquals(0f, p.maxCorrectionPx);
        assertEquals(lag, p.pendingCount());
    }

    /** A shove the client could not predict shows up as one correction, then prediction agrees again. */
    @Test void unpredictedShoveIsCorrectedOnce() {
        final int lag = 3;
        DiscPredictor p = new DiscPredictor(0);
        DiscState server = new DiscState();
        ArenaSim.reset(server, 0);
        ArrayDeque<int[]> inFlight = new ArrayDeque<>();
        int serverTicks = 0;
        for (int t = 0; t < 80; t++) {
            int b = t < 30 ? Buttons.LEFT : 0;
            inFlight.add(new int[] {p.predict(b, true), b});
            if (inFlight.size() <= lag) continue;
            int[] in = inFlight.poll();
            ArenaSim.stepPlayer(server, in[1], false);
            serverTicks++;
            boolean shoved = serverTicks == 40;
            if (shoved) ArenaSim.applyShove(server, server.x - (10 << 16), server.y, server.x, server.y);
            p.reconcile(server, in[0]);
            // the replayed pending inputs now start from the shoved velocity: one visible correction
            if (shoved) assertTrue(p.lastCorrectionPx > 5, "correction " + p.lastCorrectionPx);
            else assertEquals(0f, p.lastCorrectionPx, 1e-6, "tick " + t);
        }
    }

    @Test void frozenInputsReplayFrozen() {
        DiscPredictor p = new DiscPredictor(1);
        DiscState server = new DiscState();
        ArenaSim.reset(server, 1);
        int seq = 0;
        for (int t = 0; t < 10; t++) {
            seq = p.predict(Buttons.RIGHT, false);
            ArenaSim.stepPlayer(server, 0, true);
        }
        p.reconcile(server, seq);
        assertEquals(0f, p.lastCorrectionPx);
        int[] s = new int[3], b = new int[3];
        p.predict(Buttons.RIGHT, false);
        assertEquals(1, p.recentInputs(s, b));
        assertEquals(0, b[0], "nothing is sent outside the running phase");
    }

    @Test void remoteDiscsBecomeRemoteCars() {
        HillCodec.RemoteDisc[] in = new HillCodec.RemoteDisc[4];
        in[2] = new HillCodec.RemoteDisc(800, 1600, 0, 512, 5, HillCodec.FLAG_DASHING);
        in[3] = new HillCodec.RemoteDisc(800, 1600, -256, 0, 5, HillCodec.FLAG_RESPAWNING);
        var cars = RemoteDiscs.toCars(in);
        assertNull(cars[0]);
        assertEquals(64, cars[2].qh); // north = a quarter turn
        assertEquals(512, cars[2].qs);
        assertEquals(HillCodec.FLAG_DASHING, cars[2].flags);
        assertEquals(128, cars[3].qh);
        assertEquals(0, cars[3].qs, "respawning discs do not dead-reckon");
    }
}
