package party.netclient.metrics;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NetMetricsTest {
    private static final long Q = NetMetrics.SAMPLE_NS;

    private static NetMetrics.Counters counters(long sent, long received, long bytesSent, long bytesReceived,
                                                long acked, int remoteSeq) {
        return new NetMetrics.Counters(sent, received, bytesSent, bytesReceived, acked, 3, 2, 1,
                remoteSeq, 62_000, 7_000);
    }

    @Test void ratesFromCounterDeltas() {
        NetMetrics m = new NetMetrics();
        m.sample(counters(0, 0, 0, 0, 0, 0xFFFF), 0);
        // 250 ms later: 8 packets / 800 bytes out, 9 packets / 1800 bytes in
        m.sample(counters(8, 9, 800, 1800, 8, 8), Q);
        NetSnapshot s = m.snapshot();
        assertEquals(32, s.pktsOutPerSec(), 0.01);
        assertEquals(36, s.pktsInPerSec(), 0.01);
        assertEquals(3200, s.bytesOutPerSec(), 0.01);
        assertEquals(7200, s.bytesInPerSec(), 0.01);
        assertEquals(62, s.rttMs(), 0.01);
        assertEquals(7, s.rttVarMs(), 0.01);
        assertEquals(3, s.resends());
        assertEquals(1, s.rttHistory().length);
    }

    @Test void lossOutIsUnackedShareOfSent() {
        NetMetrics m = new NetMetrics();
        m.sample(counters(0, 0, 0, 0, 0, 0), 0);
        m.sample(counters(100, 0, 0, 0, 90, 0), Q);
        assertEquals(10, m.snapshot().lossOutPct(), 0.01);
    }

    @Test void lossInFromSequenceGaps() {
        NetMetrics m = new NetMetrics();
        m.sample(counters(0, 0, 0, 0, 0, 100), 0);
        // remote seq advanced 200 but only 190 packets arrived
        m.sample(counters(0, 190, 0, 0, 0, 300), Q);
        assertEquals(5, m.snapshot().lossInPct(), 0.01);
    }

    @Test void lossInHandlesSequenceWrap() {
        NetMetrics m = new NetMetrics();
        m.sample(counters(0, 0, 0, 0, 0, 65500), 0);
        m.sample(counters(0, 100, 0, 0, 0, 64), Q); // 100 sequence numbers across the wrap
        assertEquals(0, m.snapshot().lossInPct(), 0.01);
    }

    @Test void lossWindowForgetsOldSamples() {
        NetMetrics m = new NetMetrics();
        long t = 0;
        m.sample(counters(0, 0, 0, 0, 0, 0), t);
        m.sample(counters(100, 0, 0, 0, 50, 0), t += Q);     // a bad quarter second
        long sent = 100, acked = 50;
        for (int i = 0; i < 10; i++) {
            sent += 100; acked += 100;
            m.sample(counters(sent, 0, 0, 0, acked, 0), t += Q);
        }
        assertEquals(0, m.snapshot().lossOutPct(), 0.01);
    }

    @Test void historyIsCappedAndOldestFirst() {
        NetMetrics m = new NetMetrics();
        for (int i = 0; i <= NetMetrics.HISTORY + 10; i++) {
            m.sample(new NetMetrics.Counters(0, 0, 0, 0, 0, 0, 0, 0, 0, i * 1000L, 0), i * Q);
        }
        float[] rtt = m.snapshot().rttHistory();
        assertEquals(NetMetrics.HISTORY, rtt.length);
        assertEquals(11, rtt[0], 0.01);
        assertEquals(NetMetrics.HISTORY + 10, rtt[rtt.length - 1], 0.01);
    }

    @Test void jitterFollowsRfc3550() {
        NetMetrics m = new NetMetrics();
        long tick = 33_333_333L;
        // perfectly periodic arrivals: no jitter
        for (int i = 0; i < 50; i++) m.onSnapshotArrival(i, i * tick + 5_000_000L);
        m.sample(counters(0, 0, 0, 0, 0, 0), 0);
        m.sample(counters(0, 0, 0, 0, 0, 0), Q);
        assertEquals(0, m.snapshot().jitterMs(), 0.001);
        // alternate +-4 ms: |D| = 8 ms every time, J converges towards 8 ms
        for (int i = 50; i < 400; i++) m.onSnapshotArrival(i, i * tick + (i % 2 == 0 ? 4_000_000L : -4_000_000L));
        m.sample(counters(0, 0, 0, 0, 0, 0), 2 * Q);
        assertEquals(8, m.snapshot().jitterMs(), 0.1);
    }
}
