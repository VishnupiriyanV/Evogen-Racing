package evogen.common.net;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RendezvousCodecTest {
    private final ByteBuffer b = ByteBuffer.allocate(RendezvousCodec.MAX_DATAGRAM);

    @Test void registerAndLookupRoundTrip() {
        RendezvousCodec.encodeRegister(b, new RendezvousCodec.Register(0xFFFFFFFFL));
        b.flip();
        assertEquals(6, b.remaining());
        assertEquals(MsgType.RV_REGISTER, RendezvousCodec.readType(b));
        assertEquals(new RendezvousCodec.Register(0xFFFFFFFFL), RendezvousCodec.decodeRegister(b));
        b.clear();
        RendezvousCodec.encodeLookup(b, new RendezvousCodec.Lookup(42));
        b.flip();
        assertEquals(MsgType.RV_LOOKUP, RendezvousCodec.readType(b));
        assertEquals(new RendezvousCodec.Lookup(42), RendezvousCodec.decodeLookup(b));
        assertFalse(b.hasRemaining());
    }

    @Test void peerRoundTripsWithIpv4AndIpv6() throws Exception {
        for (String ip : new String[] {"203.0.113.9", "2001:db8::7"}) {
            b.clear();
            var m = new RendezvousCodec.Peer(RendezvousCodec.ROLE_JOINER, 0xDEADBEEFL, new InetSocketAddress(InetAddress.getByName(ip), 65535));
            RendezvousCodec.encodePeer(b, m);
            assertTrue(b.position() <= RendezvousCodec.MAX_DATAGRAM);
            b.flip();
            assertEquals(MsgType.RV_PEER, RendezvousCodec.readType(b));
            assertEquals(m, RendezvousCodec.decodePeer(b));
            assertFalse(b.hasRemaining());
        }
    }

    @Test void punchRelayAndRoomCodes() {
        RendezvousCodec.encodePunch(b);
        assertTrue(RendezvousCodec.isPunch(b.array(), b.position()));
        assertFalse(RendezvousCodec.isPunch(b.array(), 3));
        b.clear();
        RendezvousCodec.encodeRelay(b, new RendezvousCodec.Relay(7, RendezvousCodec.ROLE_HOST));
        b.flip();
        assertEquals(new RendezvousCodec.Relay(7, RendezvousCodec.ROLE_HOST), RendezvousCodec.decodeRelay(b));
        for (long room : new long[] {0, 1, 0xCAFEBABEL, 0xFFFFFFFFL}) {
            assertEquals(room, RendezvousCodec.parseRoom(RendezvousCodec.roomCode(room)));
            assertEquals(room, RendezvousCodec.parseRoom(RendezvousCodec.roomCode(room).toLowerCase()));
        }
        assertThrows(IllegalArgumentException.class, () -> RendezvousCodec.parseRoom("ZZZZZZZ"), "more than 32 bits");
        assertThrows(IllegalArgumentException.class, () -> RendezvousCodec.parseRoom("ABC"));
    }

    @Test void othersAreNotRendezvous() {
        b.put((byte) 0xA7).put((byte) 0x5A).flip();
        assertEquals(RendezvousCodec.NOT_RENDEZVOUS, RendezvousCodec.readType(b));
    }
}
