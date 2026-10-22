package evogen.common.math;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FixedTrigTest {
    @Test void cardinalAngles() {
        assertEquals(0, FixedTrig.sin(0));
        assertEquals(65536, FixedTrig.sin(16384));
        assertEquals(0, FixedTrig.sin(32768));
        assertEquals(-65536, FixedTrig.sin(49152));
        assertEquals(65536, FixedTrig.cos(0));
        assertEquals(-65536, FixedTrig.cos(32768));
    }
    @Test void symmetry() {
        for (int a = 0; a < 65536; a += 64) {
            assertEquals(FixedTrig.sin(a), -FixedTrig.sin(a + 32768), "a=" + a);
        }
    }
    @Test void tableNotEdited() {
        assertEquals(EXPECTED_CHECKSUM, FixedTrig.checksum());
    }
    static final long EXPECTED_CHECKSUM = 1070730269237863256L;
}
