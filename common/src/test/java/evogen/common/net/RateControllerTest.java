package evogen.common.net;

import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RateControllerTest {
    private static final long MS = 1_000_000L;
    private static final long RTT_US = 100_000L;
    private static final long STEP_NS = 10 * MS;
    private static final int PACKET_BYTES = 300;

    /** Synthetic connection: one 300-byte packet every 10 ms (30 kB/s offered), every 10th lost while loss is on. */
    private static final class Synthetic {
        final RateController rc = new RateController();
        long now, acked, lost, n;

        void run(long durationNs, boolean loss) {
            long end = now + durationNs;
            while (now < end) {
                rc.onSent(PACKET_BYTES, now);
                if (loss && n % 10 == 0) lost++;
                else acked++;
                n++;
                rc.update(now, acked, lost, RTT_US);
                now += STEP_NS;
            }
        }
    }

    @Test void tenPercentLossHalvesTheRateWithinThreeRttsAndItRecoversWithinTenSeconds() {
        Synthetic s = new Synthetic();
        s.run(10_000 * MS, false);
        long before = s.rc.rateBps();
        assertTrue(before >= 30_000, "no loss: the rate grows to cover the 30 kB/s offered, got " + before);
        assertTrue(before <= 2 * 30_000 + 3_000, "and stops near twice the demand, got " + before);

        s.run(3 * RTT_US * 1000, true);
        long after = s.rc.rateBps();
        assertTrue(after <= before / 2, "10 % loss halves the rate within 3 RTTs: " + before + " -> " + after);

        s.run(2_000 * MS, true);
        assertEquals(RateController.MIN_BPS, s.rc.rateBps(), "sustained loss drives it to the floor");

        long recoveredAt = -1;
        for (int i = 0; i < 1000 && recoveredAt < 0; i++) {
            s.run(STEP_NS, false);
            if (s.rc.rateBps() >= 30_000) recoveredAt = (i + 1) * STEP_NS;
        }
        assertTrue(recoveredAt > 0 && recoveredAt <= 10_000 * MS, "recovers to the offered rate within 10 s, took " + recoveredAt / MS + " ms");
        System.out.printf("  rate %d B/s -> %d after 3 RTTs of 10 %% loss; floor -> 30 kB/s again in %d ms%n",
                before, after, recoveredAt / MS);
    }

    @Test void risingSrttCutsTheRateButLoopbackJitterDoesNot() {
        RateController rc = new RateController();
        long now = 0, acked = 0;
        for (int i = 0; i < 300; i++) { rc.onSent(100, now); rc.update(now, acked += 1, 0, i % 2 == 0 ? 200 : 450); now += STEP_NS; }
        assertEquals(0, rc.decreases, "0.2 -> 0.45 ms is jitter, not a queue");
        long r = rc.rateBps();
        for (int i = 0; i < 100; i++) { rc.onSent(100, now); rc.update(now, acked += 1, 0, 60_000); now += STEP_NS; }
        assertTrue(rc.decreases > 0 && rc.rateBps() < r, "SRTT 0.2 -> 60 ms is a standing queue");
    }

    @Test void theFloorIsOneSnapshotEveryThreeTicks() {
        RateController rc = new RateController();
        long now = 0;
        for (int i = 0; i < 200; i++) { rc.update(now, 0, i * 10L, RTT_US); now += 2 * RTT_US * 1000; }
        int sent = 0;
        for (int tick = 0; tick < 300; tick++) {
            if (rc.allowSnapshot(1000, now)) { rc.onSent(1000, now); sent++; }
            now += 33 * MS;
        }
        assertEquals(100, sent, "at the minimum rate exactly every third snapshot goes out");
        rc.setEnabled(false);
        assertTrue(rc.allowSnapshot(1000, now), "control off never skips");
    }

    @Test void connectionCountsLossFromAcks() {
        ConnectionTest.Wire wire = new ConnectionTest.Wire(99, 0.10, 0);
        Connection[] ends = new Connection[2];
        ends[0] = new Connection(p -> wire.send(p, 1), new ConnectionTest.Recorder(), 0);
        ends[1] = new Connection(p -> wire.send(p, 0), new ConnectionTest.Recorder(), 0);
        ByteBuffer body = ByteBuffer.allocate(4);
        for (int tick = 0; tick < 3000; tick++) {
            while (!wire.q.isEmpty() && wire.q.peek().due() <= wire.now) {
                ConnectionTest.Wire.InFlight f = wire.q.poll();
                ends[f.toEnd()].onPacket(ByteBuffer.wrap(f.data()), wire.now);
            }
            for (Connection c : ends) { body.clear(); body.putInt(tick).flip(); c.sendUnreliable(0x31, body, tick, wire.now); }
            for (Connection c : ends) c.pollOutgoing(wire.now);
            wire.now += 33 * MS;
        }
        Connection a = ends[0];
        long lossPermille = a.packetsLost * 1000 / a.packetsSent;
        System.out.printf("  10 %% wire loss: %d of %d packets declared lost (%d spurious), last interval %d permille%n",
                a.packetsLost, a.packetsSent, a.spuriousLosses, a.lossPermille());
        assertTrue(lossPermille >= 70 && lossPermille <= 130, "loss estimate ~10 %, got " + lossPermille + " permille");
    }

    /**
     * Experiment (E-NET-7): a server sends 262-byte snapshots at 30 Hz (63 kbps) over a 48 kbps
     * bottleneck with a 1 s drop-tail queue and 25 ms each way. Without control the queue fills and every
     * snapshot is a second old; with control the server skips snapshots and the queue stays short.
     */
    @Test void bandwidthLimitedLinkQueueingDelayWithAndWithoutControl() {
        Result off = runBottleneck(false);
        Result on = runBottleneck(true);
        System.out.printf("  48 kbps bottleneck, 63 kbps offered, last 30 s of 60:%n");
        System.out.printf("    control off: delay avg %d ms p95 %d ms, %d snapshots/s, %d queue drops%n", off.avgMs, off.p95Ms, off.perSecond, off.queueDrops);
        System.out.printf("    control on : delay avg %d ms p95 %d ms, %d snapshots/s, %d queue drops, %d skipped, rate %d B/s%n",
                on.avgMs, on.p95Ms, on.perSecond, on.queueDrops, on.skipped, on.rate);
        assertTrue(off.avgMs > 500, "without control the bottleneck queue fills: " + off.avgMs + " ms");
        assertTrue(on.avgMs * 4 < off.avgMs, "control keeps queueing delay down: " + on.avgMs + " vs " + off.avgMs + " ms");
        assertTrue(on.perSecond >= 10, "the floor still delivers at least 10 snapshots/s: " + on.perSecond);
    }

    private record Result(long avgMs, long p95Ms, long perSecond, long queueDrops, long skipped, long rate) {}

    private static Result runBottleneck(boolean control) {
        final int snapshotBody = 250;
        final long duration = 60_000 * MS, measureFrom = 30_000 * MS, tickNs = 33_333_333L;
        Conditioner down = new Conditioner(1), up = new Conditioner(2);
        down.setProfile(new ConditionerProfile("t", "t", 25, 0, 0, 0, false, 48));
        up.setProfile(new ConditionerProfile("t", "t", 25, 0, 0, 0, false));
        long[] now = {0};
        long[] delays = new long[4000];
        int[] count = {0};
        Connection server = new Connection(p -> { byte[] d = new byte[p.remaining()]; p.get(d); down.submit(d, d.length, now[0]); },
                new ConnectionTest.Recorder(), 0);
        Connection client = new Connection(p -> { byte[] d = new byte[p.remaining()]; p.get(d); up.submit(d, d.length, now[0]); },
                new Connection.Listener() {
                    @Override public void onMessage(int channel, int type, ByteBuffer body) {
                        long sentAt = body.getLong();
                        if (sentAt >= measureFrom && count[0] < delays.length) delays[count[0]++] = now[0] - sentAt;
                    }
                }, 0);
        server.rate().setEnabled(control);
        ByteBuffer snap = ByteBuffer.allocate(snapshotBody), input = ByteBuffer.allocate(8);
        int tick = 0;
        for (long nextTick = 0; now[0] < duration; now[0] += MS) {
            down.pump(now[0], (d, n) -> client.onPacket(ByteBuffer.wrap(d, 0, n), now[0]));
            up.pump(now[0], (d, n) -> server.onPacket(ByteBuffer.wrap(d, 0, n), now[0]));
            if (now[0] >= nextTick) {
                nextTick += tickNs;
                snap.clear();
                snap.putLong(now[0]).position(snapshotBody).flip();
                if (server.rate().allowSnapshot(snapshotBody + Header.SIZE, now[0])) server.sendUnreliable(0x31, snap, tick, now[0]);
                input.clear();
                input.putLong(tick++).flip();
                client.sendUnreliable(0x30, input, -1, now[0]);
            }
            server.pollOutgoing(now[0]);
            client.pollOutgoing(now[0]);
        }
        long[] d = Arrays.copyOf(delays, count[0]);
        Arrays.sort(d);
        long sum = 0;
        for (long x : d) sum += x;
        return new Result(sum / Math.max(1, d.length) / MS, d.length == 0 ? 0 : d[d.length * 95 / 100] / MS,
                d.length / 30, down.queueDrops, server.rate().snapshotsSkipped, server.rate().rateBps());
    }
}
