package evogen.common.net;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SeqTest {
    @Test void simpleOrdering() {
        assertTrue(Seq.isMoreRecent(2, 1));
        assertFalse(Seq.isMoreRecent(1, 2));
        assertFalse(Seq.isMoreRecent(5, 5));
    }
    @Test void acrossWraparoundBoundary() {
        assertTrue(Seq.isMoreRecent(0, 65535));
        assertTrue(Seq.isMoreRecent(10, 65530));
        assertFalse(Seq.isMoreRecent(65535, 0));
        assertFalse(Seq.isMoreRecent(65530, 10));
    }
    @Test void diffIsSigned() {
        assertEquals(2, Seq.diff(1, 65535));
        assertEquals(-2, Seq.diff(65535, 1));
        assertEquals(0, Seq.diff(7, 7));
        assertEquals(100, Seq.diff(150, 50));
    }
    @Test void nextWraps() {
        assertEquals(0, Seq.next(65535));
        assertEquals(1, Seq.next(0));
    }
}
