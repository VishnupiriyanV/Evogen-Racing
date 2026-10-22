package evogen.common.net;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HeaderTest {
    @Test void headerIsExactlyTwelveBytes() {
        ByteBuffer b = ByteBuffer.allocate(64);
        new Header().write(b);
        assertEquals(12, b.position());
        assertEquals(12, Header.SIZE);
    }
    @Test void roundTripsHighValues() {
        Header h = new Header();
        h.flags = Header.F_RELIABLE | Header.F_ORDERED | Header.F_DELTA;
        h.type = 0xFF; h.channel = 3; h.seq = 65535; h.ack = 40000; h.ackBits = 0xFFFFFFFF;
        ByteBuffer b = ByteBuffer.allocate(64);
        h.write(b);
        b.flip();
        Header r = new Header();
        assertTrue(r.read(b));
        assertEquals(h.flags, r.flags);
        assertEquals(255, r.type);
        assertEquals(3, r.channel);
        assertEquals(65535, r.seq);   // masked: never negative
        assertEquals(40000, r.ack);
        assertEquals(0xFFFFFFFF, r.ackBits);
    }
    @Test void rejectsWrongProtoAndShortBuffers() {
        ByteBuffer b = ByteBuffer.allocate(12);
        b.put(0, (byte) 0x00);
        assertFalse(new Header().read(b));
        assertFalse(new Header().read(ByteBuffer.allocate(5)));
    }
}
