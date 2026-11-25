package evogen.common.net;

import java.util.ArrayDeque;
import java.util.PriorityQueue;
import java.util.SplittableRandom;

public final class Conditioner {
    public interface Sink { void deliver(byte[] data, int len); }

    private static final long MS = 1_000_000L;
    private static final long TCP_MIN_RETRANSMIT_NS = 200 * MS;
    private static final int PERMILLE = 1000;
    private static final int BUFFER_SIZE = 1500;
    /** Nanoseconds to serialise one byte at 1 kbps: 8 bits / 1000 bit/s. */
    private static final long NS_PER_BYTE_AT_1KBPS = 8_000_000L;
    /** Drop-tail bottleneck queue: a packet that would wait longer than this is dropped (a deep home-router buffer). */
    public static final long MAX_QUEUE_NS = 1_000 * MS;

    private static final class Item {
        final byte[] data = new byte[BUFFER_SIZE];
        int len;
        long releaseNs;
        long order;
    }

    private final SplittableRandom random;
    private final PriorityQueue<Item> queue = new PriorityQueue<>((a, b) ->
            a.releaseNs != b.releaseNs ? Long.compare(a.releaseNs, b.releaseNs) : Long.compare(a.order, b.order));
    private final ArrayDeque<Item> pool = new ArrayDeque<>();

    private volatile ConditionerProfile profile = ConditionerProfile.PERFECT;
    private volatile boolean tcpEmulation;
    private volatile long rttHintNs = 100 * MS;

    private long lastReleaseNs = Long.MIN_VALUE;
    private long tcpHoldUntilNs = Long.MIN_VALUE;
    private long submitted;
    private long linkFreeAtNs = Long.MIN_VALUE;

    public long dropped, duplicated, held, queueDrops, oversize;

    public Conditioner(long seed) {
        this.random = new SplittableRandom(seed);
    }

    public void setProfile(ConditionerProfile p) { profile = p; }
    public ConditionerProfile profile() { return profile; }
    public void setTcpEmulation(boolean on) { tcpEmulation = on; }
    public boolean tcpEmulation() { return tcpEmulation; }
    public void setRttHintNs(long ns) { rttHintNs = ns; }

    public void submit(byte[] data, int len, long nowNs) {
        if (len > BUFFER_SIZE) { // never fits a pooled buffer; a peer must not be able to crash the loop with it
            oversize++;
            return;
        }
        ConditionerProfile p = profile;
        if (tcpEmulation) {
            submitTcp(p, data, len, nowNs);
            return;
        }
        if (roll(p.lossPermille())) {
            dropped++;
            return;
        }
        long sentNs = p.limitKbps() > 0 ? throughBottleneck(p, len, nowNs) : nowNs;
        if (sentNs == Long.MIN_VALUE) {
            queueDrops++;
            return;
        }
        enqueue(data, len, releaseTime(p, sentNs));
        if (roll(p.dupPermille())) {
            duplicated++;
            enqueue(data, len, releaseTime(p, sentNs));
        }
    }

    /** When the last bit leaves a link of {@code limitKbps}, or MIN_VALUE if its queue is full. */
    private long throughBottleneck(ConditionerProfile p, int len, long nowNs) {
        long start = Math.max(nowNs, linkFreeAtNs);
        if (start - nowNs > MAX_QUEUE_NS) return Long.MIN_VALUE;
        linkFreeAtNs = start + len * NS_PER_BYTE_AT_1KBPS / p.limitKbps();
        return linkFreeAtNs;
    }

    private void submitTcp(ConditionerProfile p, byte[] data, int len, long nowNs) {
        if (roll(p.lossPermille())) {
            long retransmitAt = nowNs + Math.max(TCP_MIN_RETRANSMIT_NS, 2 * rttHintNs);
            tcpHoldUntilNs = Math.max(tcpHoldUntilNs, retransmitAt);
        }
        long release = releaseTime(p, nowNs);
        if (release < tcpHoldUntilNs) {
            release = tcpHoldUntilNs;
            held++;
        }
        release = Math.max(release, lastReleaseNs);
        lastReleaseNs = release;
        enqueue(data, len, release);
    }

    private long releaseTime(ConditionerProfile p, long nowNs) {
        long delay = p.oneWayDelayMs() * MS;
        if (p.jitterMs() > 0) {
            delay += random.nextLong(-p.jitterMs() * MS, p.jitterMs() * MS + 1);
        }
        long release = nowNs + Math.max(0, delay);
        if (!p.reorder() && !tcpEmulation) {
            release = Math.max(release, lastReleaseNs);
            lastReleaseNs = release;
        }
        return release;
    }

    private boolean roll(int permille) {
        return permille > 0 && random.nextInt(PERMILLE) < permille;
    }

    private void enqueue(byte[] data, int len, long releaseNs) {
        Item it = pool.isEmpty() ? new Item() : pool.pollFirst();
        System.arraycopy(data, 0, it.data, 0, len);
        it.len = len;
        it.releaseNs = releaseNs;
        it.order = submitted++;
        queue.add(it);
    }

    public void pump(long nowNs, Sink sink) {
        while (!queue.isEmpty() && queue.peek().releaseNs <= nowNs) {
            Item it = queue.poll();
            sink.deliver(it.data, it.len);
            pool.addLast(it);
        }
    }

    public int queued() { return queue.size(); }
}
