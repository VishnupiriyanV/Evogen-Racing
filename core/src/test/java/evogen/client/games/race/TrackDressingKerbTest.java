package evogen.client.games.race;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class TrackDressingKerbTest {
    private static final float BLOCK = 0.9f;

    /** Regression: the old float-epsilon loop never finished far along a long circuit (client froze on PART_START). */
    @Test
    void terminatesFarAlongLongCircuits() {
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            int[] blocks = {0};
            for (float d0 = 0; d0 < 60_000f; d0 += 3.7f) {
                for (int parity = 0; parity < 2; parity++) {
                    TrackDressing.forEachKerbBlock(d0, d0 + 3.7f, parity, BLOCK, (t0, t1) -> blocks[0]++);
                }
            }
            assertTrue(blocks[0] > 0);
        });
    }

    @Test
    void blocksOfBothParitiesTileTheSegment() {
        float d0 = 12_345.6f, d1 = 12_352.9f;
        float[] covered = {0};
        for (int parity = 0; parity < 2; parity++) {
            TrackDressing.forEachKerbBlock(d0, d1, parity, BLOCK, (t0, t1) -> {
                assertTrue(t0 >= 0 && t1 <= 1.0001f && t1 > t0);
                covered[0] += t1 - t0;
            });
        }
        assertEquals(1f, covered[0], 1e-3f);
    }

    @Test
    void zeroLengthSegmentEmitsNothing() {
        int[] n = {0};
        TrackDressing.forEachKerbBlock(5f, 5f, 0, BLOCK, (t0, t1) -> n[0]++);
        assertEquals(0, n[0]);
    }
}
