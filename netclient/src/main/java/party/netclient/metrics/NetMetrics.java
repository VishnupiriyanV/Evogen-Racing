package party.netclient.metrics;

import party.common.game.GameConstants;
import party.common.net.Connection;
import party.common.net.Seq;

/**
 * Turns Connection counters into rates and loss estimates every 250 ms. Lives on the net thread;
 * other threads only read the published snapshot.
 */
public final class NetMetrics {
    public static final long SAMPLE_NS = 250_000_000L;
    public static final int HISTORY = 120;
    private static final int LOSS_WINDOW = 8;   // samples, so 2 s
    private static final int SEQ_UNSET = 0xFFFF;
    private static final float NS_PER_MS = 1_000_000f;

    /** The raw cumulative numbers one sample needs; split out so tests can fake them. */
    public record Counters(long packetsSent, long packetsReceived, long bytesSent, long bytesReceived,
                           long acksReceived, long resends, long duplicates, long outOfOrder,
                           int remoteSeq, long srttUs, long rttvarUs) {
        public static Counters of(Connection c) {
            return new Counters(c.packetsSent, c.packetsReceived, c.bytesSent, c.bytesReceived,
                    c.acksReceived, c.resends, c.duplicates, c.outOfOrder,
                    c.remoteSeq(), c.rtt().srttUs(), c.rtt().rttvarUs());
        }
    }

    // ring of the last LOSS_WINDOW + 1 samples for windowed loss
    private final Counters[] window = new Counters[LOSS_WINDOW + 1];
    private int windowCount;
    private int windowHead;

    private final float[][] history = new float[6][HISTORY];
    private int historyCount;
    private int historyHead;

    private Counters last;
    private long lastSampleNs;
    private float lossInPct, lossOutPct;

    private boolean haveTransit;
    private long lastTransitNs;
    private double jitterNs;

    private volatile String presetLabel = "perfect";
    private volatile boolean tcp;
    private volatile NetSnapshot published = NetSnapshot.EMPTY;

    public void setPresetLabel(String label) { presetLabel = label; }
    public void setTcp(boolean on) { tcp = on; }

    /** Call every net-loop iteration; only does work once per 250 ms. */
    public void sample(Connection c, long nowNs) {
        if (last != null && nowNs - lastSampleNs < SAMPLE_NS) return;
        sample(Counters.of(c), nowNs);
    }

    public void sample(Counters now, long nowNs) {
        if (last == null) {
            last = now;
            lastSampleNs = nowNs;
            pushWindow(now);
            return;
        }
        float secs = (nowNs - lastSampleNs) / 1e9f;
        float bytesIn = (now.bytesReceived() - last.bytesReceived()) / secs;
        float bytesOut = (now.bytesSent() - last.bytesSent()) / secs;
        float pktsIn = (now.packetsReceived() - last.packetsReceived()) / secs;
        float pktsOut = (now.packetsSent() - last.packetsSent()) / secs;
        pushWindow(now);
        updateLoss(now);
        last = now;
        lastSampleNs = nowNs;

        float rttMs = now.srttUs() / 1000f;
        float jitterMs = (float) (jitterNs / NS_PER_MS);
        pushHistory(rttMs, jitterMs, lossInPct, lossOutPct, bytesIn, bytesOut);
        published = new NetSnapshot(rttMs, now.rttvarUs() / 1000f, jitterMs, lossInPct, lossOutPct,
                bytesIn, bytesOut, pktsIn, pktsOut, now.resends(), now.duplicates(), now.outOfOrder(),
                presetLabel, tcp,
                copy(0), copy(1), copy(2), copy(3), copy(4), copy(5));
    }

    private void updateLoss(Counters now) {
        Counters then = window[(windowHead - windowCount + window.length) % window.length];
        long sent = now.packetsSent() - then.packetsSent();
        long acked = now.acksReceived() - then.acksReceived();
        lossOutPct = sent > 0 ? clampPct(100f * (sent - acked) / sent) : 0;

        long received = now.packetsReceived() - then.packetsReceived();
        int expected = then.remoteSeq() == SEQ_UNSET ? 0 : Seq.diff(now.remoteSeq(), then.remoteSeq());
        lossInPct = expected > 0 ? clampPct(100f * (1f - (float) received / expected)) : 0;
    }

    /**
     * RFC 3550 interarrival jitter on snapshot ticks: transit = arrival - send time, where the
     * send time is the tick times the tick length (the unknown clock offset cancels out in D).
     */
    public void onSnapshotArrival(int serverTick, long nowNs) {
        long transit = nowNs - serverTick * GameConstants.TICK_NS;
        if (haveTransit) {
            long d = Math.abs(transit - lastTransitNs);
            jitterNs += (d - jitterNs) / 16.0;
        }
        lastTransitNs = transit;
        haveTransit = true;
    }

    public NetSnapshot snapshot() { return published; }

    private void pushWindow(Counters c) {
        window[windowHead] = c;
        windowHead = (windowHead + 1) % window.length;
        if (windowCount < window.length) windowCount++;
    }

    private void pushHistory(float... values) {
        for (int i = 0; i < values.length; i++) history[i][historyHead] = values[i];
        historyHead = (historyHead + 1) % HISTORY;
        if (historyCount < HISTORY) historyCount++;
    }

    private float[] copy(int series) {
        float[] out = new float[historyCount];
        int start = (historyHead - historyCount + HISTORY) % HISTORY;
        for (int i = 0; i < historyCount; i++) out[i] = history[series][(start + i) % HISTORY];
        return out;
    }

    private static float clampPct(float v) {
        return Math.max(0f, Math.min(100f, v));
    }
}
