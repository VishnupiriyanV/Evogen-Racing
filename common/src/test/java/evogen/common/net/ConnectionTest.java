package evogen.common.net;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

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

        long step = 5_000_000L;
        long limit = 600_000_000_000L;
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

    /** Drives two ends over a lossy wire until {@code done} or 10 simulated minutes. */
    private static void pump(Wire wire, Connection[] ends, java.util.function.BooleanSupplier done) {
        long step = 5_000_000L, limit = 600_000_000_000L;
        while (wire.now < limit && !done.getAsBoolean()) {
            while (!wire.q.isEmpty() && wire.q.peek().due() <= wire.now) {
                Wire.InFlight f = wire.q.poll();
                ends[f.toEnd()].onPacket(ByteBuffer.wrap(f.data()), wire.now);
            }
            ends[0].pollOutgoing(wire.now);
            ends[1].pollOutgoing(wire.now);
            wire.now += step;
        }
    }

    /** Message i: 4-byte index then a pattern derived from it; big ones are 4096 bytes. */
    private static byte[] message(int i, int len) {
        byte[] m = new byte[len];
        ByteBuffer.wrap(m).putInt(i);
        for (int k = 4; k < len; k++) m[k] = (byte) (i * 7 + k * 13);
        return m;
    }

    @Test void fourKilobyteMessagesArriveIntactAndInOrderAtThirtyPercentLoss() {
        Wire wire = new Wire(4242, 0.30, 0.05);
        List<byte[]> got = new ArrayList<>();
        Connection[] ends = new Connection[2];
        ends[0] = new Connection(p -> wire.send(p, 1), (ch, t, b) -> { }, 0);
        ends[1] = new Connection(p -> wire.send(p, 0), (ch, t, b) -> {
            if (ch != Connection.CH_SESSION) return;
            byte[] m = new byte[b.remaining()];
            b.get(m);
            got.add(m);
        }, 0);
        int total = 2000;
        for (int i = 0; i < total; i++) {
            int len = i % 2 == 0 ? 4096 : 4 + i % 50;   // 1000 big ones interleaved with 1000 small
            ends[0].sendReliable(Connection.CH_SESSION, 0x11, message(i, len));
        }
        pump(wire, ends, () -> got.size() == total);
        assertEquals(total, got.size(), "every message delivered exactly once");
        for (int i = 0; i < total; i++) {
            int len = i % 2 == 0 ? 4096 : 4 + i % 50;
            assertArrayEquals(message(i, len), got.get(i), "message " + i + " intact and in order");
        }
        assertEquals(1000, ends[1].messagesReassembled);
        assertEquals(4000, ends[1].fragmentsReceived, "4096 B = 4 fragments of " + Connection.FRAG_CHUNK);
        System.out.printf("  1000 x 4 KB + 1000 small on CH_SESSION at 30 %% loss: %.1f s simulated, %d resends%n",
                wire.now / 1e9, ends[0].resends);
    }

    @Test void fragmentsReassembleOnTheUnorderedChannel() {
        Wire wire = new Wire(77, 0.30, 0.05);
        boolean[] seen = new boolean[200];
        int[] count = {0};
        Connection[] ends = new Connection[2];
        ends[0] = new Connection(p -> wire.send(p, 1), (ch, t, b) -> { }, 0);
        ends[1] = new Connection(p -> wire.send(p, 0), (ch, t, b) -> {
            byte[] m = new byte[b.remaining()];
            b.get(m);
            int i = ByteBuffer.wrap(m).getInt();
            assertArrayEquals(message(i, 3000 + i), m);
            assertFalse(seen[i], "delivered once");
            seen[i] = true;
            count[0]++;
        }, 0);
        for (int i = 0; i < 200; i++) ends[0].sendReliable(Connection.CH_TURN, 0x25, message(i, 3000 + i));
        pump(wire, ends, () -> count[0] == 200);
        assertEquals(200, count[0]);
        assertEquals(0, ends[1].fragGroupsDropped);
    }

    @Test void tooLargeAMessageIsRefused() {
        Connection c = new Connection(p -> { }, (ch, t, b) -> { }, 0);
        assertThrows(IllegalArgumentException.class, () -> c.sendReliable(Connection.CH_SESSION, 0x11, new byte[Connection.MAX_MESSAGE + 1]));
        c.sendReliable(Connection.CH_SESSION, 0x11, new byte[Connection.MAX_MESSAGE]);
        assertEquals(Connection.MAX_FRAGMENTS, c.pendingReliable(Connection.CH_SESSION));
    }

    @Test void sixteenPlayerSessionStartIsOneMessage() {
        List<evogen.common.game.PlayerInfo> players = new ArrayList<>();
        for (int i = 0; i < 16; i++) players.add(new evogen.common.game.PlayerInfo(i, "Zoë-Ångström" + (char) ('A' + i), i, i, i % 2 == 0, true));
        List<Integer> calendar = new ArrayList<>();
        for (int i = 0; i < 255; i++) calendar.add(i % 13);
        var start = new evogen.common.game.SessionCodec.SessionStart(255, calendar, players);
        ByteBuffer b = ByteBuffer.allocate(Connection.MAX_MESSAGE);
        evogen.common.game.SessionCodec.encodeSessionStart(b, start);
        List<byte[]> wire = new ArrayList<>();
        Connection a = new Connection(p -> { byte[] d = new byte[p.remaining()]; p.get(d); wire.add(d); }, (ch, t, x) -> { }, 0);
        List<evogen.common.game.SessionCodec.SessionStart> got = new ArrayList<>();
        Connection r = new Connection(p -> { }, (ch, t, x) -> got.add(evogen.common.game.SessionCodec.decodeSessionStart(x)), 0);
        a.sendReliable(Connection.CH_SESSION, MsgType.SESSION_START, b.array(), 0, b.position());
        a.pollOutgoing(0);
        for (byte[] d : wire) r.onPacket(ByteBuffer.wrap(d), 0);
        assertEquals(1, got.size());
        assertEquals(start.players().size(), got.get(0).players().size());
        assertEquals(start, got.get(0));
        System.out.printf("  16-player SESSION_START with 16-byte names and a 255-track calendar: %d B, %d packet(s)%n",
                b.position(), wire.size());
    }

    @Test void timesOutWhenPeerGoesSilent() {
        Connection c = new Connection(p -> {}, new Recorder(), 0);
        assertFalse(c.isTimedOut(4_000_000_000L));
        assertTrue(c.isTimedOut(5_100_000_000L));
    }

    @Test void lossIsDetectedWhenTheSeqSpaceStartsHigh() {
        Wire wire = new Wire(77, 0.30, 0.0);
        Recorder recA = new Recorder(), recB = new Recorder();
        Connection[] ends = new Connection[2];
        ends[0] = new Connection(p -> wire.send(p, 1), recA, 0);
        ends[1] = new Connection(p -> wire.send(p, 0), recB, 0);
        ends[0].startAtSeq(40_000);
        byte[] buf = new byte[4];
        for (int i = 0; i < 300; i++) { ByteBuffer.wrap(buf).putInt(i); ends[0].sendReliable(Connection.CH_SESSION, 0x11, buf); }
        pump(wire, ends, () -> recB.session.size() == 300);
        assertEquals(300, recB.session.size());
        assertTrue(ends[0].packetsLost > 0, "loss scan starts at the first sent seq, not at 0");
    }
}
