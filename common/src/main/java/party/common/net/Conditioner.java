package party.common.net;

import java.util.ArrayDeque;
import java.util.PriorityQueue;
import java.util.SplittableRandom;

/**
 * Impairs one direction of traffic: drop, duplicate, delay with jitter, optionally reorder.
 * submit() and pump() must be called from one thread; the profile and the TCP flag may be
 * changed from any thread.
 *
 * In TCP emulation nothing is lost. A "dropped" packet and everything after it is held until
 * dropTime + max(200 ms, 2 * SRTT), which is what a kernel retransmit plus in-order delivery
 * looks like from the application (head-of-line blocking, docs/03 §8).
 */
public final class Conditioner {
    public interface Sink { void deliver(byte[] data, int len); }

    private static final long MS = 1_000_000L;
    private static final long TCP_MIN_RETRANSMIT_NS = 200 * MS;
    private static final int PERMILLE = 1000;
    private static final int BUFFER_SIZE = 1500;

    private static final class Item {
        final byte[] data = new byte[BUFFER_SIZE];
        int len;
        long releaseNs;
        long order;
    }

    private final SplittableRandom random;
    // earliest release first; equal release times keep submission order
    private final PriorityQueue<Item> queue = new PriorityQueue<>((a, b) ->
            a.releaseNs != b.releaseNs ? Long.compare(a.releaseNs, b.releaseNs) : Long.compare(a.order, b.order));
    private final ArrayDeque<Item> pool = new ArrayDeque<>();

    private volatile ConditionerProfile profile = ConditionerProfile.PERFECT;
    private volatile boolean tcpEmulation;
    private volatile long rttHintNs = 100 * MS;

    private long lastReleaseNs = Long.MIN_VALUE;
    private long tcpHoldUntilNs = Long.MIN_VALUE;
    private long submitted;

    public long dropped, duplicated, held;

    public Conditioner(long seed) {
        this.random = new SplittableRandom(seed);
    }

    public void setProfile(ConditionerProfile p) { profile = p; }
    public ConditionerProfile profile() { return profile; }
    public void setTcpEmulation(boolean on) { tcpEmulation = on; }
    public boolean tcpEmulation() { return tcpEmulation; }
    public void setRttHintNs(long ns) { rttHintNs = ns; }

    /** Copies the packet; it may be dropped, duplicated or delayed. */
    public void submit(byte[] data, int len, long nowNs) {
        ConditionerProfile p = profile;
        if (tcpEmulation) {
            submitTcp(p, data, len, nowNs);
            return;
        }
        if (roll(p.lossPermille())) {
            dropped++;
            return;
        }
        enqueue(data, len, releaseTime(p, nowNs));
        if (roll(p.dupPermille())) {
            duplicated++;
            enqueue(data, len, releaseTime(p, nowNs));
        }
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
        // a byte stream never reorders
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

    /** Delivers every packet whose release time has come, in release order. */
    public void pump(long nowNs, Sink sink) {
        while (!queue.isEmpty() && queue.peek().releaseNs <= nowNs) {
            Item it = queue.poll();
            sink.deliver(it.data, it.len);
            pool.addLast(it);
        }
    }

    public int queued() { return queue.size(); }
}
