package party.netclient.race;

import org.junit.jupiter.api.Test;
import party.common.game.race.RemoteCar;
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
        b.add(12, car(1, 160, 80, 0, 0)); // 1/8 px units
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
        // halfway from 250 to 6 through 0 is 256 = 0, not 128
        float turns = p.heading / (float) (Math.PI * 2);
        assertEquals(1.0f, turns, 0.01f);
    }

    @Test void extrapolatesThenFreezesAfter7AndAHalfTicks() {
        SnapshotBuffer b = new SnapshotBuffer();
        b.add(0, car(0, 0, 0, 0, 256)); // heading east, 1 px/tick
        SnapshotBuffer.Pose p = new SnapshotBuffer.Pose();
        b.sample(0, 5, p);
        assertEquals(SnapshotBuffer.Mode.EXTRAPOLATING, p.mode);
        assertEquals(5f, p.x, 1e-3);
        b.sample(0, 20, p);
        assertEquals(SnapshotBuffer.Mode.FROZEN, p.mode);
        assertEquals(7.5f, p.x, 1e-3);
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
