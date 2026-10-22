package evogen.common.net;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AckTrackerTest {
    @Test void gappedSequenceProducesExpectedBits() {
        AckTracker t = new AckTracker();
        for (int s : new int[]{0, 1, 2, 4, 5, 7}) t.onReceive(s);
        assertEquals(7, t.ack());
        // received relative to 7: 6? no(bit0) 5 yes(bit1) 4 yes(bit2) 3 no(bit3) 2 yes(bit4) 1 yes(bit5) 0 yes(bit6)
        assertEquals(0b1110110, t.ackBits());
    }
    @Test void decodeRoundTrip() {
        AckTracker t = new AckTracker();
        int[] got = {100, 98, 97, 90, 69, 67};   // 69 is 31 behind (bit 30, kept); 67 is 33 behind (too old)
        for (int s : got) t.onReceive(s);
        int[] out = new int[33];
        int n = AckTracker.decode(t.ack(), t.ackBits(), out);
        java.util.Set<Integer> set = new java.util.HashSet<>();
        for (int i = 0; i < n; i++) set.add(out[i]);
        assertEquals(java.util.Set.of(100, 98, 97, 90, 69), set);
    }
    @Test void outOfOrderAndDuplicates() {
        AckTracker t = new AckTracker();
        assertEquals(AckTracker.NEW, t.onReceive(10));
        assertEquals(AckTracker.NEW, t.onReceive(12));
        assertEquals(AckTracker.NEW_OUT_OF_ORDER, t.onReceive(11));
        assertEquals(AckTracker.DUPLICATE, t.onReceive(11));
        assertEquals(AckTracker.DUPLICATE, t.onReceive(12));
        assertEquals(AckTracker.TOO_OLD, t.onReceive(12 - 40));
    }
    @Test void worksAcrossWraparound() {
        AckTracker t = new AckTracker();
        t.onReceive(65534);
        t.onReceive(65535);
        t.onReceive(1);
        assertEquals(1, t.ack());
        // 0 missing (bit0), 65535 yes (bit1), 65534 yes (bit2)
        assertEquals(0b110, t.ackBits());
    }
    @Test void shiftOf32And33() {
        AckTracker t = new AckTracker();
        t.onReceive(0);
        t.onReceive(32);
        assertEquals(1 << 31, t.ackBits());      // 0 is exactly 32 behind
        AckTracker u = new AckTracker();
        u.onReceive(0);
        u.onReceive(33);
        assertEquals(0, u.ackBits());            // 0 fell out of the window
    }
    @Test void ackBeforeAnythingReceivedIsSentinel() {
        AckTracker t = new AckTracker();
        assertEquals(0xFFFF, t.ack());
        assertEquals(0, t.ackBits());
    }
}
