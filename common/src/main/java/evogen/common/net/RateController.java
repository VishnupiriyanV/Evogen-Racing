package evogen.common.net;

/**
 * AIMD send-rate budget for one connection (RFC 8085 §3.1: an application sending a steady stream
 * over UDP must react to congestion). Once per RTT it looks at the packets acked and lost in that
 * interval: below 2 % loss the rate grows 5 %; at 5 % loss or more, or when SRTT has risen 50 % over
 * its minimum (a queue is building), the rate is multiplied by 0.7. Between the two it holds.
 *
 * <p>The rate is spent through a token bucket: every packet sent drains it, and
 * {@link #allowSnapshot} says whether a snapshot fits. Reliable messages are never refused; they just
 * drain the bucket. The floor is one snapshot every {@value #FLOOR_EVERY_TICKS} ticks whatever the
 * budget, so a viewer on a congested link still sees the race. Integer arithmetic only.
 */
public final class RateController {
    public static final long INITIAL_BPS = 32_000L;
    public static final long MIN_BPS = 1_000L;
    public static final long MAX_BPS = 2_000_000L;
    public static final int INCREASE_PERCENT = 5;
    public static final int DECREASE_PERMILLE = 700;
    public static final int LOSS_LOW_PERMILLE = 20;
    public static final int LOSS_HIGH_PERMILLE = 50;
    public static final int SRTT_RISE_PERCENT = 150;
    /** SRTT must also rise this much in absolute terms, so loopback jitter (0.2 → 0.4 ms) is not congestion. */
    public static final long SRTT_RISE_MIN_US = 20_000L;
    public static final long MIN_INTERVAL_NS = 50_000_000L;
    public static final int MIN_SAMPLES = 8;
    public static final int FLOOR_EVERY_TICKS = 3;
    /** Do not grow past twice what was actually offered: an unused budget is untested (rate inflation). */
    public static final int DEMAND_HEADROOM = 2;
    /** Bucket depth: 100 ms of the rate. */
    private static final long BUCKET_DIVISOR = 10;
    private static final long NS_PER_S = 1_000_000_000L;
    private static final int PERCENT = 100;
    private static final int PERMILLE = 1000;

    private boolean enabled = true;
    private long rateBps = INITIAL_BPS;
    private long tokens;
    private long lastRefillNs;
    private boolean started;

    private long intervalStartNs;
    private long ackedAtStart;
    private long lostAtStart;
    private long offeredInInterval;
    private long minSrttUs = Long.MAX_VALUE;
    private int skippedInRow;
    private int lastLossPermille;

    public long decreases, increases, snapshotsSkipped;

    public void setEnabled(boolean on) { enabled = on; }
    public boolean enabled() { return enabled; }
    public long rateBps() { return rateBps; }
    public int lastLossPermille() { return lastLossPermille; }

    /** Bytes one tick may spend at the current rate (the budget E-NET-2's priority snapshots fill). */
    public int bytesPerTick(int tickHz) {
        return (int) Math.min(Integer.MAX_VALUE, rateBps / tickHz);
    }

    /**
     * Feed the connection's cumulative counters; decides at most once per max(SRTT, 50 ms) and only
     * with at least {@value #MIN_SAMPLES} acked-or-lost packets in the interval.
     */
    public void update(long nowNs, long ackedTotal, long lostTotal, long srttUs) {
        if (!started) start(nowNs, ackedTotal, lostTotal);
        long interval = Math.max(MIN_INTERVAL_NS, srttUs * 1000L);
        if (nowNs - intervalStartNs < interval) return;
        long acked = ackedTotal - ackedAtStart, lost = Math.max(0, lostTotal - lostAtStart);
        if (acked + lost < MIN_SAMPLES) return;
        long elapsed = nowNs - intervalStartNs;
        int loss = (int) (lost * PERMILLE / (acked + lost));
        lastLossPermille = loss;
        if (srttUs > 0) minSrttUs = Math.min(minSrttUs, srttUs);
        boolean queueRising = minSrttUs != Long.MAX_VALUE
                && srttUs * PERCENT > minSrttUs * SRTT_RISE_PERCENT
                && srttUs - minSrttUs > SRTT_RISE_MIN_US;
        if (loss >= LOSS_HIGH_PERMILLE || queueRising) {
            rateBps = Math.max(MIN_BPS, rateBps * DECREASE_PERMILLE / PERMILLE);
            decreases++;
        } else if (loss < LOSS_LOW_PERMILLE) {
            long offeredBps = offeredInInterval * NS_PER_S / Math.max(1, elapsed);
            if (rateBps < DEMAND_HEADROOM * offeredBps) {
                rateBps = Math.min(MAX_BPS, rateBps + Math.max(1, rateBps * INCREASE_PERCENT / PERCENT));
                increases++;
            }
        }
        intervalStartNs = nowNs;
        ackedAtStart = ackedTotal;
        lostAtStart = lostTotal;
        offeredInInterval = 0;
    }

    private void start(long nowNs, long acked, long lost) {
        started = true;
        intervalStartNs = nowNs;
        lastRefillNs = nowNs;
        ackedAtStart = acked;
        lostAtStart = lost;
        tokens = bucketDepth();
    }

    /** Every packet that leaves drains the bucket (reliable ones included; they are never refused). */
    public void onSent(int bytes, long nowNs) {
        refill(nowNs);
        tokens -= bytes;
        offeredInInterval += bytes;
    }

    /** Whether a snapshot of {@code bytes} may be sent now; refusals count toward the floor. */
    public boolean allowSnapshot(int bytes, long nowNs) {
        if (!enabled) return true;
        refill(nowNs);
        if (tokens >= bytes || skippedInRow >= FLOOR_EVERY_TICKS - 1) {
            skippedInRow = 0;
            return true;
        }
        skippedInRow++;
        snapshotsSkipped++;
        offeredInInterval += bytes;
        return false;
    }

    private void refill(long nowNs) {
        if (!started) {
            start(nowNs, 0, 0);
            return;
        }
        long dt = Math.min(NS_PER_S, Math.max(0, nowNs - lastRefillNs));
        lastRefillNs = nowNs;
        tokens = Math.min(bucketDepth(), tokens + rateBps * dt / NS_PER_S);
    }

    private long bucketDepth() {
        return Math.max(Connection.MAX_PACKET, rateBps / BUCKET_DIVISOR);
    }
}
