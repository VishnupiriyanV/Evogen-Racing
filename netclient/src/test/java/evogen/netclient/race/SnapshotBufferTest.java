package evogen.netclient.race;

import org.junit.jupiter.api.Test;
import evogen.common.game.race.RemoteCar;
import static org.junit.jupiter.api.Assertions.*;

class SnapshotBufferTest {
    private static RemoteCar[] car(int id, int qx, int qy, int qh, int qs) {
        RemoteCar c = new RemoteCar();
        c.qx = qx; c.qy = qy; c.qh = qh; c.qs = qs; c.present = true;
        RemoteCar[] row = new RemoteCar[4];
        row[id] = c;
        return row;
    }

    @Test void interpolatesTheMidpoint() {
        SnapshotBuffer b = new SnapshotBuffer();
        b.add(10, car(1, 0, 0, 0, 0));
        b.add(12, car(1, 80, 40, 0, 0)); // 1/4 px units (RemoteCar.POS_SHIFT 14)
        SnapshotBuffer.Pose p = new SnapshotBuffer.Pose();
        assertTrue(b.sample(1, 11, p));
        assertEquals(SnapshotBuffer.Mode.INTERPOLATING, p.mode);
        assertEquals(10f, p.x, 1e-4);
        assertEquals(5f, p.y, 1e-4);
        assertEquals(1, b.bufferDepth(1, 11));
    }

    @Test void headingWrapsTheShortWay() {
        SnapshotBuffer b = new SnapshotBuffer();
        b.add(0, car(2, 0, 0, 250, 0));
        b.add(2, car(2, 0, 0, 6, 0));
        SnapshotBuffer.Pose p = new SnapshotBuffer.Pose();
        b.sample(2, 1, p);
        float turns = p.heading / (float) (Math.PI * 2);
        assertEquals(1.0f, turns, 0.01f);
    }

    @Test void extrapolatesThenFreezesAfter7AndAHalfTicks() {
        SnapshotBuffer b = new SnapshotBuffer();
        b.add(0, car(0, 0, 0, 0, 256));
        SnapshotBuffer.Pose p = new SnapshotBuffer.Pose();
        b.sample(0, 5, p);
        assertEquals(SnapshotBuffer.Mode.EXTRAPOLATING, p.mode);
        assertEquals(5f, p.x, 1e-3);
        b.sample(0, 20, p);
        assertEquals(SnapshotBuffer.Mode.FROZEN, p.mode);
        assertEquals(7.5f, p.x, 1e-3);
    }

    @Test void carsSentAtDifferentRatesInterpolateBetweenTheirOwnSamples() {
        SnapshotBuffer b = new SnapshotBuffer();
        for (int t = 0; t <= 20; t++) {
            RemoteCar[] row = car(1, 4 * t, 0, 0, 256);        // near car: every tick (1 px a tick in 1/4 px)
            if (t % 10 == 0) {
                RemoteCar far = new RemoteCar();
                far.qx = 4 * t; far.qs = 256; far.present = true;   // far car: every 10 ticks
                row[2] = far;
            }
            b.add(t, row);
        }
        SnapshotBuffer.Pose p = new SnapshotBuffer.Pose();
        assertTrue(b.sample(2, 15, p));
        assertEquals(SnapshotBuffer.Mode.INTERPOLATING, p.mode);
        assertEquals(15f, p.x, 1e-3);
        assertTrue(b.sample(2, 30, p), "10 ticks after its last sample");
        assertEquals(SnapshotBuffer.Mode.EXTRAPOLATING, p.mode, "may dead-reckon across its own 10-tick interval");
        assertTrue(b.sample(2, 32.5, p));
        assertEquals(SnapshotBuffer.Mode.FROZEN, p.mode);
        assertEquals(31f, p.x, 1e-3, "limit = own interval + 1 tick");
        assertEquals(7.5f, SnapshotBuffer.extrapolationLimit(20, 19), 1e-6, "every-tick cars keep the 250 ms rule");
    }

    @Test void baselinesAreFoundByExactTick() {
        SnapshotBuffer b = new SnapshotBuffer();
        RemoteCar[] row = car(1, 1, 1, 1, 1);
        b.add(70, row);
        assertSame(row, b.remotesAt(70));
        assertNull(b.remotesAt(6), "same ring slot, different tick");
        assertNull(b.remotesAt(71));
    }
}
