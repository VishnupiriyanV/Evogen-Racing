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

    /** The same inputs as full analog levels. */
    static int[] asAnalog(int[] in) {
        int[] out = new int[in.length];
        for (int i = 0; i < in.length; i++) {
            int b = in[i];
            out[i] = Buttons.analog(Buttons.throttle(b), Buttons.brake(b), Buttons.steer(b), (b & Buttons.ACTION) != 0);
        }
        return out;
    }

    @Test void fullAnalogLevelsDriveExactlyLikeButtons() {
        int[] in = inputs(42, 600);
        assertEquals(run(in), run(asAnalog(in)));
    }

    private static CarState straight(int input, int ticks) {
        CarState s = new CarState();
        s.reset(Tracks.NEON_LOOP, 0);
        for (int i = 0; i < ticks; i++) CarSim.step(s, input, false, Tracks.NEON_LOOP);
        return s;
    }

    @Test void partThrottleAcceleratesSlowerAndHoldsAPartOfTopSpeed() {
        CarState half = straight(Buttons.analog(8, 0, 0, false), 4);
        CarState full = straight(Buttons.THROTTLE, 4);
        assertTrue(half.speed < full.speed, half.speed + " vs " + full.speed);
        CarState held = straight(Buttons.analog(5, 0, 0, false), 90);
        int limit = (int) ((long) CarSim.MAX_SPEED * 5 / Buttons.PEDAL_FULL);
        assertTrue(Math.abs(held.speed - limit) <= CarSim.ACCEL, "held near " + limit + ", was " + held.speed);
    }

    @Test void partBrakeSlowsLessThanFullBrake() {
        CarState a = straight(Buttons.THROTTLE, 30), b = new CarState();
        b.copyFrom(a);
        CarSim.step(a, Buttons.analog(0, 5, 0, false), false, Tracks.NEON_LOOP);
        CarSim.step(b, Buttons.BRAKE, false, Tracks.NEON_LOOP);
        assertTrue(a.speed > b.speed);
    }

    @Test void halfLockTurnsAboutHalfAsMuch() {
        CarState a = straight(Buttons.THROTTLE, 30), b = new CarState();
        b.copyFrom(a);
        int h0 = a.heading;
        CarSim.step(a, Buttons.analog(Buttons.PEDAL_FULL, 0, 64, false), false, Tracks.NEON_LOOP);
        CarSim.step(b, Buttons.THROTTLE | Buttons.LEFT, false, Tracks.NEON_LOOP);
        int half = (short) (a.heading - h0), full = (short) (b.heading - h0);
        assertTrue(full > 0 && half > 0);
        assertEquals(full * 64 / Buttons.STEER_FULL, half, 1);
    }

    @Test void sixHundredInputsAreDeterministic() {
        int[] in = inputs(42, 600);
        assertEquals(run(in), run(in));
    }

    @Test void matchesKnownHash() {
        assertEquals(EXPECTED_HASH_600, run(inputs(42, 600)));
    }
    // Changes on purpose whenever the handling model changes (sideways velocity and slip-based grip,
    // then barriers, then the engine power curve and combined grip on 2026-12-01, then real scale on 2026-12-02:
    // speeds x22/9 and Neon Loop enlarged by the same factor); every client and the server must agree on it.
    static final long EXPECTED_HASH_600 = 2372344682620585872L;

    /** Entry point for the second JVM: prints the 600-input hash of every track. */
    public static void main(String[] args) {
        System.out.println(allTracksHash());
    }

    static String allTracksHash() {
        StringBuilder sb = new StringBuilder();
        int[] in = inputs(42, 600);
        for (Track t : Tracks.ALL) {
            CarState s = new CarState();
            s.reset(t, 0);
            for (int b : in) CarSim.step(s, b, false, t);
            sb.append(t.name).append('=').append(s.hash()).append(';');
        }
        return sb.toString();
    }

    @Test void sameHashesInASecondJvm() throws Exception {
        String javaBin = java.nio.file.Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process p = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"), CarSimTest.class.getName())
                .redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes()).trim();
        assertEquals(0, p.waitFor());
        assertEquals(allTracksHash(), out, "a fresh JVM must simulate every track bit for bit the same");
    }

    @Test void reconciliationReplayIsExact() {
        int[] in = inputs(7, 300);
        CarState server = new CarState(); server.reset(Tracks.NEON_LOOP, 1);
        CarState client = new CarState(); client.reset(Tracks.NEON_LOOP, 1);
        for (int b : in) CarSim.step(client, b, false, Tracks.NEON_LOOP);
        for (int i = 0; i < 200; i++) CarSim.step(server, in[i], false, Tracks.NEON_LOOP);
        CarState replay = new CarState(); replay.copyFrom(server);
        for (int i = 200; i < 300; i++) CarSim.step(replay, in[i], false, Tracks.NEON_LOOP);
        assertTrue(replay.sameAs(client), "replayed state must equal predicted state exactly");
    }

    @Test void frozenCarDoesNotMove() {
        CarState s = new CarState(); s.reset(Tracks.NEON_LOOP, 0);
        long h = s.hash();
        for (int i = 0; i < 90; i++) CarSim.step(s, Buttons.THROTTLE, true, Tracks.NEON_LOOP);
        assertEquals(h, s.hash());
    }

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
