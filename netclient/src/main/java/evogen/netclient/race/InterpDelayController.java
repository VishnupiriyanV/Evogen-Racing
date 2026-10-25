package evogen.netclient.race;

import evogen.common.game.GameConstants;

/**
 * Adaptive interpolation delay (E-NET-4). Target = one tick + 2 x snapshot inter-arrival jitter + one extra tick
 * per 5 % snapshot loss; the delay moves toward the target by at most one tick per second and stays in 1..12 ticks.
 *
 * <p>Jitter here is the peak of the inter-arrival deviation |D| (RFC 3550 §A.8's transit difference,
 * D = (R_j - R_i) - (S_j - S_i), with S = serverTick x tick length) over the last {@link #WINDOW} snapshots.
 * The RFC's smoothed mean (J += (|D| - J) / 16) is also kept for display, but the buffer has to cover the late
 * snapshots, not the average one, so the peak is what sizes the delay. Loss comes from the connection's ack-based
 * estimate when the caller provides it ({@link #setTransportLossPct}); server-tick gaps are only a fallback,
 * because congestion control (E-NET-7) skips snapshots on purpose and those gaps are not loss.
 * Doubles are fine here: netclient is not simulation code.
 */
public final class InterpDelayController {
    public static final int MIN_TICKS = 1, MAX_TICKS = 12;
    /** Snapshots in the jitter / loss window (2 s at 30 Hz). */
    public static final int WINDOW = 60;
    public static final double LOSS_PCT_PER_TICK = 5.0;
    public static final long STEP_NS = 1_000_000_000L;
    private static final double TICK_NS = GameConstants.TICK_NS;
    private static final double RFC_GAIN = 1.0 / 16;

    private final double[] dev = new double[WINDOW];
    private final int[] gap = new int[WINDOW];
    private int count, head;
    private boolean hasLast;
    private int lastTick;
    private long lastArrivalNs;
    private double rfcJitterNs;
    private int delayTicks;
    private long lastStepNs;
    private boolean stepped;
    private double transportLossPct = -1;

    public InterpDelayController(int initialTicks) {
        delayTicks = clamp(initialTicks);
    }

    /** Every received snapshot (also stale or reordered ones). */
    public void onSnapshot(int serverTick, long nowNs) {
        if (hasLast && serverTick <= lastTick) return;      // reordered/duplicate: not an inter-arrival sample
        if (hasLast) {
            double d = (nowNs - lastArrivalNs) - (serverTick - lastTick) * TICK_NS;
            rfcJitterNs += (Math.abs(d) - rfcJitterNs) * RFC_GAIN;
            dev[head] = Math.abs(d);
            gap[head] = serverTick - lastTick - 1;
            head = (head + 1) % WINDOW;
            if (count < WINDOW) count++;
        }
        hasLast = true;
        lastTick = serverTick;
        lastArrivalNs = nowNs;
    }

    /** Peak inter-arrival deviation in the window, in ticks. */
    public double jitterTicks() {
        double max = 0;
        for (int i = 0; i < count; i++) max = Math.max(max, dev[i]);
        return max / TICK_NS;
    }

    /** RFC 3550 smoothed jitter in ms (display). */
    public double rfcJitterMs() { return rfcJitterNs / 1e6; }

    /** Inbound packet loss measured by the transport (NetMetrics lossInPct); negative = unknown. */
    public void setTransportLossPct(double pct) { transportLossPct = pct; }

    /** Inbound loss in percent: the transport's estimate, else snapshots missing from the server-tick sequence. */
    public double lossPct() {
        if (transportLossPct >= 0) return transportLossPct;
        int missing = 0;
        for (int i = 0; i < count; i++) missing += gap[i];
        int expected = count + missing;
        return expected == 0 ? 0 : 100.0 * missing / expected;
    }

    public int targetTicks() {
        double t = 1 + 2 * jitterTicks() + Math.floor(lossPct() / LOSS_PCT_PER_TICK);
        return clamp((int) Math.ceil(t - 1e-9));
    }

    /** Call every frame or tick; returns the delay to use, moved by at most one tick per second. */
    public int update(long nowNs) {
        if (!stepped) {
            stepped = true;
            lastStepNs = nowNs;
        }
        if (nowNs - lastStepNs >= STEP_NS) {
            lastStepNs = nowNs;
            int target = targetTicks();
            if (target > delayTicks) delayTicks++;
            else if (target < delayTicks) delayTicks--;
        }
        return delayTicks;
    }

    public int delayTicks() { return delayTicks; }

    private static int clamp(int t) {
        return Math.max(MIN_TICKS, Math.min(MAX_TICKS, t));
    }
}
