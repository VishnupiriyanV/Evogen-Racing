package evogen.common.game.race;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CarSimTest {
    static int[] inputs(long seed, int n) {
        SplittableRandom r = new SplittableRandom(seed);
        int[] in = new int[n];
        for (int i = 0; i < n; i++) {
            int b = 0;
            if (r.nextInt(10) < 8) b |= Buttons.THROTTLE;
            if (r.nextInt(10) < 1) b |= Buttons.BRAKE;
            int s = r.nextInt(10);
            if (s < 3) b |= Buttons.LEFT; else if (s < 6) b |= Buttons.RIGHT;
            in[i] = b;
        }
        return in;
    }

    static long run(int[] in) {
        CarState s = new CarState();
        s.reset(Tracks.NEON_LOOP, 0);
        for (int b : in) CarSim.step(s, b, false, Tracks.NEON_LOOP);
        return s.hash();
    }

    @Test void sixHundredInputsAreDeterministic() {
        int[] in = inputs(42, 600);
        assertEquals(run(in), run(in));
    }

    /** If this fails on your machine, something in common/ is not deterministic. Do not just update the constant. */
    @Test void matchesKnownHash() {
        assertEquals(EXPECTED_HASH_600, run(inputs(42, 600)));
    }
    static final long EXPECTED_HASH_600 = 30097980775894341L;

    @Test void reconciliationReplayIsExact() {
        int[] in = inputs(7, 300);
        CarState server = new CarState(); server.reset(Tracks.NEON_LOOP, 1);
        CarState client = new CarState(); client.reset(Tracks.NEON_LOOP, 1);
        for (int b : in) CarSim.step(client, b, false, Tracks.NEON_LOOP);       // client predicted all 300
        for (int i = 0; i < 200; i++) CarSim.step(server, in[i], false, Tracks.NEON_LOOP); // server processed 200
        CarState replay = new CarState(); replay.copyFrom(server);               // snap to authority...
        for (int i = 200; i < 300; i++) CarSim.step(replay, in[i], false, Tracks.NEON_LOOP); // ...replay pending
        assertTrue(replay.sameAs(client), "replayed state must equal predicted state exactly");
    }

    @Test void frozenCarDoesNotMove() {
        CarState s = new CarState(); s.reset(Tracks.NEON_LOOP, 0);
        long h = s.hash();
        for (int i = 0; i < 90; i++) CarSim.step(s, Buttons.THROTTLE, true, Tracks.NEON_LOOP);
        assertEquals(h, s.hash());
    }

    /** Simple steering autopilot (test-only; floats are fine in tests) proves the tuning allows a 3-lap finish. */
    @Test void autopilotFinishesThreeLaps() {
        Track t = Tracks.NEON_LOOP;
        CarState s = new CarState(); s.reset(t, 0);
        int target = 1;
        int ticks = 0;
        while (!s.finished && ticks < 30 * 180) {
            double px = s.x / 65536.0, py = s.y / 65536.0;
            double tx = t.xs[target], ty = t.ys[target];
            if (Math.hypot(tx - px, ty - py) < 45) { target = (target + 1) % t.xs.length; tx = t.xs[target]; ty = t.ys[target]; }
            double want = Math.atan2(ty - py, tx - px);
            double have = s.heading / 65536.0 * 2 * Math.PI;
            double err = Math.atan2(Math.sin(want - have), Math.cos(want - have));
            int b = 0;
            if (err > 0.06) b |= Buttons.LEFT; else if (err < -0.06) b |= Buttons.RIGHT;
            if (Math.abs(err) < 0.9 || s.speed < (3 << 16)) b |= Buttons.THROTTLE; else b |= Buttons.BRAKE;
            CarSim.step(s, b, false, t);
            ticks++;
        }
        System.out.printf("  autopilot finished=%b in %d ticks (%.1f s)%n", s.finished, ticks, ticks / 30.0);
        assertTrue(s.finished, "autopilot should finish 3 laps within 3 minutes");
    }
}
