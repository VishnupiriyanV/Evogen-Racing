package evogen.netclient.race;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import evogen.common.game.GameConstants;
import static org.junit.jupiter.api.Assertions.*;

class InterpDelayControllerTest {
    private static final long TICK = GameConstants.TICK_NS;
    private static final long MS = 1_000_000L;

    /** Feeds snapshot ticks [from, to) whose arrival time is nominal + jitter, in arrival order. */
    private static long feed(InterpDelayController c, int from, int to, long t0, int jitterMs, SplittableRandom r,
                             int[] maxDelayOut) {
        long[] arrival = new long[to - from];
        for (int i = 0; i < arrival.length; i++) {
            long j = jitterMs == 0 ? 0 : r.nextLong(-jitterMs * MS, jitterMs * MS + 1);
            arrival[i] = t0 + (long) (from + i) * TICK + j;
        }
        Integer[] order = new Integer[arrival.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Long.compare(arrival[a], arrival[b]));
        long now = 0;
        for (int k : order) {
            now = arrival[k];
            c.onSnapshot(from + k, now);
            int d = c.update(now);
            if (maxDelayOut != null) maxDelayOut[0] = Math.max(maxDelayOut[0], d);
        }
        return now;
    }

    @Test void steadyArrivalsSettleAtThreeTicksOrLess() {
        InterpDelayController c = new InterpDelayController(3);
        feed(c, 0, 30 * 10, 0, 0, null, null);
        assertTrue(c.delayTicks() <= 3, "delay " + c.delayTicks());
        assertEquals(1, c.delayTicks(), "no jitter, no loss: one tick");
    }

    @Test void jitterRaisesTheDelayWithinFiveSecondsAndItComesBackWithinFifteen() {
        SplittableRandom r = new SplittableRandom(4);
        InterpDelayController c = new InterpDelayController(3);
        feed(c, 0, 30 * 5, 0, 0, r, null);                       // 5 s calm
        int calm = c.delayTicks();
        double rise = -1, fall = -1;
        for (int s = 5; s < 10; s++) {                           // 5 s of +-40 ms jitter
            feed(c, 30 * s, 30 * (s + 1), 0, 40, r, null);
            if (rise < 0 && c.delayTicks() >= 5) rise = s + 1 - 5;
        }
        assertTrue(c.delayTicks() >= 5, "after 5 s of jitter: " + c.delayTicks() + " (calm " + calm + ")");
        int peak = c.delayTicks();
        for (int s = 10; s < 25; s++) {                          // jitter stops: 15 s calm
            feed(c, 30 * s, 30 * (s + 1), 0, 0, r, null);
            if (fall < 0 && c.delayTicks() <= calm) fall = s + 1 - 10;
        }
        System.out.printf("interp delay: calm %d, >= 5 ticks after %.0f s of +-40 ms jitter (peak %d), back to %d after %.0f s%n",
                calm, rise, peak, calm, fall);
        assertTrue(rise > 0 && rise <= 5);
        assertTrue(fall > 0 && fall <= 15, "back after " + fall + " s");
    }

    @Test void changesAtMostOneTickPerSecondAndStaysInRange() {
        InterpDelayController c = new InterpDelayController(1);
        SplittableRandom r = new SplittableRandom(9);
        long t = 0;
        int prev = c.delayTicks();
        for (int s = 0; s < 20; s++) {
            int from = s * 30;
            for (int i = 0; i < 30; i++) {
                if (r.nextInt(100) < 40) continue;                 // 40 % loss
                long now = (long) (from + i) * TICK + r.nextLong(0, 200 * MS);
                c.onSnapshot(from + i, now);
                int d = c.update(now);
                assertTrue(Math.abs(d - prev) <= 1);
                assertTrue(d >= InterpDelayController.MIN_TICKS && d <= InterpDelayController.MAX_TICKS);
                prev = d;
                t = now;
            }
        }
        assertTrue(c.lossPct() > 20, "loss estimate " + c.lossPct());
        assertTrue(t > 0);
    }

    @Test void lossAddsOneTickPerFivePercent() {
        InterpDelayController c = new InterpDelayController(3);
        for (int tick = 0; tick < 600; tick++) {
            if (tick % 10 == 5) continue;                         // exactly 10 % lost, no jitter
            c.onSnapshot(tick, tick * TICK);
        }
        assertEquals(10.0, c.lossPct(), 0.5);
        assertEquals(1 + 2, c.targetTicks(), "1 tick + 0 jitter + 2 ticks for 10 % loss");
    }
}
