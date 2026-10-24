package evogen.common.net;

import java.nio.ByteBuffer;
import java.util.PriorityQueue;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PmtuTest {
    private static final long MS = 1_000_000L;

    /** A path that silently drops datagrams above {@code limit} bytes, 10 ms each way. */
    private static final class Path {
        record InFlight(long due, long order, byte[] data, int toEnd) {}
        final PriorityQueue<InFlight> q = new PriorityQueue<>((a, b) -> a.due != b.due ? Long.compare(a.due, b.due) : Long.compare(a.order, b.order));
        final int limit;
        long now, order, tooBig, largestDelivered, largestNonProbeAfterSearch;
        boolean[] searchDone = new boolean[2];
        Path(int limit) { this.limit = limit; }
        void send(ByteBuffer pkt, int toEnd) {
            byte[] d = new byte[pkt.remaining()];
            pkt.get(d);
            if (searchDone[1 - toEnd]) largestNonProbeAfterSearch = Math.max(largestNonProbeAfterSearch, d.length);
            if (d.length > limit) { tooBig++; return; }
            largestDelivered = Math.max(largestDelivered, d.length);
            q.add(new InFlight(now + 10 * MS, order++, d, toEnd));
        }
    }

    private static Connection[] run(Path path, boolean auth, long durationNs) {
        Connection[] ends = new Connection[2];
        ends[0] = new Connection(p -> path.send(p, 1), (ch, t, b) -> { }, 0);
        ends[1] = new Connection(p -> path.send(p, 0), (ch, t, b) -> { }, 0);
        if (auth) for (Connection c : ends) c.setAuth(new PacketAuth(PacketAuth.key(3, 4)));
        ByteBuffer body = ByteBuffer.allocate(Connection.MAX_PAYLOAD);
        int tick = 0;
        for (long next = 0; path.now < durationNs; path.now += MS) {
            while (!path.q.isEmpty() && path.q.peek().due() <= path.now) {
                Path.InFlight f = path.q.poll();
                ends[f.toEnd()].onPacket(ByteBuffer.wrap(f.data()), path.now);
            }
            if (path.now >= next) {
                next += 33 * MS;
                body.clear();
                body.position(200).flip();   // a 16-car-sized snapshot
                ends[0].sendUnreliable(MsgType.SNAPSHOT, body, tick++, path.now);
            }
            for (int i = 0; i < 2; i++) {
                ends[i].pollOutgoing(path.now);
                path.searchDone[i] = ends[i].pmtuSearchDone();
            }
        }
        return ends;
    }

    @Test void a1280BytePathSettlesAtThe1200ProbeAndNeverSendsLarger() {
        Path path = new Path(1280);
        Connection[] ends = run(path, true, 20_000 * MS);
        for (Connection c : ends) {
            assertEquals(1200, c.pmtu());
            assertTrue(c.pmtuConfirmed(), "the 1200 probe was acked");
            assertTrue(c.pmtuSearchDone());
            assertEquals(1 + Connection.PROBE_ATTEMPTS, c.probesSent, "1200 once, 1400 three times, never 1472");
            assertEquals(0, c.packetsLost, "probe losses are not congestion");
        }
        assertEquals(2 * Connection.PROBE_ATTEMPTS, path.tooBig, "only the 1400 probes were too big");
        assertTrue(path.largestNonProbeAfterSearch <= 1200, "nothing over 1200 after the search: " + path.largestNonProbeAfterSearch);
        assertThrows(IllegalArgumentException.class, () -> ends[0].sendUnreliable(MsgType.SNAPSHOT, ByteBuffer.allocate(1200 - 19), 0, 0),
                "a body that would exceed the pmtu is refused");
    }

    @Test void anEthernetPathReaches1472() {
        Path path = new Path(1472);
        Connection[] ends = run(path, false, 10_000 * MS);
        for (Connection c : ends) {
            assertEquals(1472, c.pmtu());
            assertTrue(c.pmtuSearchDone());
            assertEquals(Connection.PROBE_SIZES.length, c.probesSent);
            assertEquals(1472 - Header.SIZE - PacketAuth.TAG_BYTES, c.maxUnreliablePayload());
        }
        assertEquals(0, path.tooBig);
        System.out.printf("  1472 path: pmtu %d after %d probes; a 16-car full snapshot (210 B) needs 1 packet, max body now %d B%n",
                ends[0].pmtu(), ends[0].probesSent, ends[0].maxUnreliablePayload());
    }
}
