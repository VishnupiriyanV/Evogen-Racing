package evogen.common.net;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DiscoveryCodecTest {
    private final ByteBuffer b = ByteBuffer.allocate(DiscoveryCodec.MAX_DATAGRAM);

    @Test void discoverRoundTripsAndIsThreeBytes() {
        DiscoveryCodec.encodeDiscover(b, new DiscoveryCodec.Discover(2));
        b.flip();
        assertArrayEquals(new byte[] {(byte) 0xA7, 0x5A, 2}, java.util.Arrays.copyOf(b.array(), b.limit()));
        assertEquals(MsgType.DISCOVER, DiscoveryCodec.readType(b));
        assertEquals(new DiscoveryCodec.Discover(2), DiscoveryCodec.decodeDiscover(b));
        assertFalse(b.hasRemaining());
    }

    @Test void announceRoundTrips() {
        var m = new DiscoveryCodec.Announce(65535, 16, 16, 2, "evogen-host-with-a-long-name-32b", 255);
        DiscoveryCodec.encodeAnnounce(b, m);
        assertTrue(b.position() <= DiscoveryCodec.MAX_DATAGRAM);
        b.flip();
        assertEquals(MsgType.ANNOUNCE, DiscoveryCodec.readType(b));
        assertEquals(m, DiscoveryCodec.decodeAnnounce(b));
        assertFalse(b.hasRemaining());
    }

    @Test void strangersAreNotDiscovery() {
        b.put((byte) 0xA7).put((byte) 0x31).flip();
        assertEquals(DiscoveryCodec.NOT_DISCOVERY, DiscoveryCodec.readType(b));
        b.clear();
        b.put((byte) 0x00).put((byte) 0x5A).flip();
        assertEquals(DiscoveryCodec.NOT_DISCOVERY, DiscoveryCodec.readType(b));
        b.clear();
        b.put((byte) 0xA7).flip();
        assertEquals(DiscoveryCodec.NOT_DISCOVERY, DiscoveryCodec.readType(b));
    }
}
