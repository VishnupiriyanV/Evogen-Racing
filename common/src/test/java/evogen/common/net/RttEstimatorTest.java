package evogen.common.net;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RttEstimatorTest {
    @Test void convergesToConstantDelay() {
        RttEstimator r = new RttEstimator();
        for (int i = 0; i < 100; i++) r.addSample(60_000);
        assertTrue(Math.abs(r.srttUs() - 60_000) <= 5_000, "srtt=" + r.srttUs());
        assertTrue(r.rtoUs() >= RttEstimator.MIN_RTO_US);
    }
    @Test void rtoIsClamped() {
        RttEstimator r = new RttEstimator();
        r.addSample(5_000_000);
        assertEquals(RttEstimator.MAX_RTO_US, r.rtoUs());
        RttEstimator s = new RttEstimator();
        for (int i = 0; i < 50; i++) s.addSample(1_000);
        assertEquals(RttEstimator.MIN_RTO_US, s.rtoUs());
    }
    @Test void ignoresNegativeSamples() {
        RttEstimator r = new RttEstimator();
        r.addSample(-5);
        assertFalse(r.hasSample());
    }
}
