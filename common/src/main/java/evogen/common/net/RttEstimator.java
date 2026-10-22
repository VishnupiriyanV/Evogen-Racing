package evogen.common.net;

public final class RttEstimator {
    public static final long MIN_RTO_US = 50_000L;
    public static final long MAX_RTO_US = 1_000_000L;

    private boolean hasSample;
    private long srttUs = 100_000L;
    private long rttvarUs = 50_000L;
    private long lastSampleUs;

    public void addSample(long sampleUs) {
        if (sampleUs < 0) return;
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
