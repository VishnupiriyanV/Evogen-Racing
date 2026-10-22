package evogen.common.net;

/**
 * Smoothed RTT and retransmission timeout per RFC 6298 (Jacobson/Karels), integer microseconds.
 *   first sample:  SRTT = R, RTTVAR = R/2
 *   later:         RTTVAR = 3/4 RTTVAR + 1/4 |SRTT - R| ;  SRTT = 7/8 SRTT + 1/8 R
 *   RTO = SRTT + max(1 ms, 4 * RTTVAR), clamped to [50 ms, 1000 ms]
 * Karn's rule is applied by the caller: never feed a sample from a retransmitted packet.
 */
public final class RttEstimator {
    public static final long MIN_RTO_US = 50_000L;
    public static final long MAX_RTO_US = 1_000_000L;

    private boolean hasSample;
    private long srttUs = 100_000L;    // assumed until the first sample
    private long rttvarUs = 50_000L;
    private long lastSampleUs;

    public void addSample(long sampleUs) {
        if (sampleUs < 0) return;      // a negative sample means someone used currentTimeMillis()
        lastSampleUs = sampleUs;
        if (!hasSample) {
            srttUs = sampleUs;
            rttvarUs = sampleUs / 2;
            hasSample = true;
            return;
        }
        long err = Math.abs(srttUs - sampleUs);
        rttvarUs = (3 * rttvarUs + err) / 4;
        srttUs = (7 * srttUs + sampleUs) / 8;
    }

    public long rtoUs() {
        long r = srttUs + Math.max(1_000L, 4 * rttvarUs);
        return Math.max(MIN_RTO_US, Math.min(MAX_RTO_US, r));
    }

    public long srttUs() { return srttUs; }
    public long rttvarUs() { return rttvarUs; }
    public long lastSampleUs() { return lastSampleUs; }
    public boolean hasSample() { return hasSample; }
}
