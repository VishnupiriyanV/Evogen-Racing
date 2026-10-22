package evogen.common.game.roulette;

import java.security.SecureRandom;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RouletteRngTest {
    @Test void commitVerifiesAndTamperIsDetected() {
        byte[] seed = new byte[32];
        new SecureRandom().nextBytes(seed);
        byte[] commit = RouletteRng.commitOf(seed);
        assertTrue(RouletteRng.verifyCommit(commit, seed));
        byte[] forged = seed.clone();
        forged[0] ^= 1;
        assertFalse(RouletteRng.verifyCommit(commit, forged), "a changed seed must fail verification");
    }
    @Test void outcomeIsDeterministicAndDependsOnEveryNonce() {
        byte[] seed = new byte[32];
        byte[][] n = new byte[4][16];
        n[0][0] = 1; n[1][0] = 2;
        byte[] o1 = RouletteRng.outcome(seed, 3, n);
        byte[] o2 = RouletteRng.outcome(seed, 3, n);
        assertArrayEquals(o1, o2);
        n[1][15] ^= 1;
        assertFalse(java.util.Arrays.equals(o1, RouletteRng.outcome(seed, 3, n)));
        assertFalse(java.util.Arrays.equals(o2, RouletteRng.outcome(seed, 4, new byte[4][16])));
    }
    @Test void derivedValuesInRangeAndRoughlyUniform() {
        int[] counts = new int[6];
        for (int i = 0; i < 6000; i++) {
            byte[] seed = RouletteRng.sha256(new byte[]{(byte) i, (byte) (i >> 8)});
            byte[] o = RouletteRng.outcome(seed, 0, null);
            int b = RouletteRng.bulletChamber(o);
            assertTrue(b >= 0 && b < 6);
            counts[b]++;
            int s = RouletteRng.spinChamber(o, 2);
            assertTrue(s >= 0 && s < 6);
            int f = RouletteRng.firstActorIndex(o, 3);
            assertTrue(f >= 0 && f < 3);
        }
        for (int c : counts) assertTrue(c > 850 && c < 1150, "counts " + java.util.Arrays.toString(counts));
    }
}
