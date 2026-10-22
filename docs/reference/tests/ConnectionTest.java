package evogen.common.net;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Two Connections joined by a fake wire that drops 30%, duplicates 5% and reorders (random delay). */
class ConnectionTest {

    static final class Wire {
        record InFlight(long due, long order, byte[] data, int toEnd) {}
        final PriorityQueue<InFlight> q = new PriorityQueue<>((a, b) -> a.due != b.due ? Long.compare(a.due, b.due) : Long.compare(a.order, b.order));
        final SplittableRandom rnd;
        final double loss, dup;
        long now, order;
        Wire(long seed, double loss, double dup) { rnd = new SplittableRandom(seed); this.loss = loss; this.dup = dup; }
        void send(ByteBuffer pkt, int toEnd) {
            byte[] d = new byte[pkt.remaining()];
            pkt.get(d);
            int copies = rnd.nextDouble() < dup ? 2 : 1;
            for (int c = 0; c < copies; c++) {
                if (rnd.nextDouble() < loss) continue;
                long delay = 20_000_000L + rnd.nextLong(40_000_000L);   // 20-60 ms one way -> reordering
                q.add(new InFlight(now + delay, order++, d, toEnd));
            }
        }
    }

    static final class Recorder implements Connection.Listener {
        final List<Integer> session = new ArrayList<>();
        final boolean[] turnSeen = new boolean[3000];
        int turnDupes, unreliableGot, ackedTags;
        public void onMessage(int ch, int type, ByteBuffer body) {
            int v = body.getInt();
            if (ch == Connection.CH_SESSION) session.add(v);
            else if (ch == Connection.CH_TURN) { if (turnSeen[v]) turnDupes++; turnSeen[v] = true; }
            else if (ch == Connection.CH_REALTIME) unreliableGot++;
        }
        public void onPacketAcked(int seq, int tag) { if (tag >= 0) ackedTags++; }
    }

    @Test void tenThousandReliableMessagesSurviveThirtyPercentLoss() {
        Wire wire = new Wire(1234, 0.30, 0.05);
        Recorder recA = new Recorder(), recB = new Recorder();
        Connection[] ends = new Connection[2];
        ends[0] = new Connection(p -> wire.send(p, 1), recA, 0);
        ends[1] = new Connection(p -> wire.send(p, 0), recB, 0);
        Connection a = ends[0], b = ends[1];

        byte[] buf = new byte[4];
        for (int i = 0; i < 10_000; i++) { ByteBuffer.wrap(buf).putInt(i); a.sendReliable(Connection.CH_SESSION, 0x11, buf); }
        for (int i = 0; i < 3_000; i++)  { ByteBuffer.wrap(buf).putInt(i); a.sendReliable(Connection.CH_TURN, 0x25, buf); }

        long step = 5_000_000L;              // 5 ms loop
        long limit = 600_000_000_000L;       // 10 simulated minutes, a safety net only
        ByteBuffer tmp = ByteBuffer.allocate(4);
        int tick = 0;
        while (wire.now < limit) {
            while (!wire.q.isEmpty() && wire.q.peek().due() <= wire.now) {
                Wire.InFlight f = wire.q.poll();
                ends[f.toEnd()].onPacket(ByteBuffer.wrap(f.data()), wire.now);
            }
            if (tick++ % 7 == 0) { tmp.clear(); tmp.putInt(tick).flip(); a.sendUnreliable(0x31, tmp, tick, wire.now); }
            a.pollOutgoing(wire.now);
            b.pollOutgoing(wire.now);
            if (recB.session.size() == 10_000 && a.pendingReliable(Connection.CH_SESSION) == 0
                && a.pendingReliable(Connection.CH_TURN) == 0) break;
            wire.now += step;
        }
        assertEquals(10_000, recB.session.size(), "all ordered messages delivered");
        for (int i = 0; i < 10_000; i++) assertEquals(i, (int) recB.session.get(i), "in order, exactly once");
        for (int i = 0; i < 3_000; i++) assertTrue(recB.turnSeen[i], "unordered message " + i + " delivered");
        assertEquals(0, recB.turnDupes, "unordered delivered exactly once");
        assertTrue(recB.unreliableGot > 0, "some unreliable messages arrive");
        assertTrue(recA.ackedTags > 0, "acks for tagged (snapshot) packets are reported");
        assertTrue(a.resends > 0, "loss forced resends");
        System.out.printf("  sim time %.1f s, A sent %d pkts, resends %d, B dupes dropped %d, srtt %d us%n",
            wire.now / 1e9, a.packetsSent, a.resends, b.duplicates, a.rtt().srttUs());
    }

    @Test void timesOutWhenPeerGoesSilent() {
        Connection c = new Connection(p -> {}, new Recorder(), 0);
        assertFalse(c.isTimedOut(4_000_000_000L));
        assertTrue(c.isTimedOut(5_100_000_000L));
    }
}
