package evogen.rendezvous;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import evogen.common.net.RendezvousCodec;
import static org.junit.jupiter.api.Assertions.*;

class RendezvousServerTest {
    private static final long ROOM = 0xABCDL;
    private static final int WAIT_MS = 500;

    private static void send(DatagramSocket s, int port, java.util.function.Consumer<ByteBuffer> enc) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(RendezvousCodec.MAX_DATAGRAM);
        enc.accept(b);
        s.send(new DatagramPacket(b.array(), b.position(), InetAddress.getLoopbackAddress(), port));
    }

    /** The next reply, or null if none arrives. */
    private static RendezvousCodec.Peer reply(DatagramSocket s) throws IOException {
        byte[] in = new byte[RendezvousCodec.MAX_DATAGRAM];
        DatagramPacket p = new DatagramPacket(in, in.length);
        try {
            s.receive(p);
        } catch (SocketTimeoutException e) {
            return null;
        }
        ByteBuffer b = ByteBuffer.wrap(in, 0, p.getLength());
        RendezvousCodec.readType(b);
        return RendezvousCodec.decodePeer(b);
    }

    private static DatagramSocket client() throws IOException {
        DatagramSocket s = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        s.setSoTimeout(WAIT_MS);
        return s;
    }

    @Test void anotherAddressCannotTakeOverARegisteredRoom() throws Exception {
        try (RendezvousServer rv = new RendezvousServer(0); DatagramSocket host = client();
             DatagramSocket thief = client(); DatagramSocket joiner = client()) {
            rv.start();
            send(host, rv.port(), b -> RendezvousCodec.encodeRegister(b, new RendezvousCodec.Register(ROOM)));
            assertNotNull(reply(host));
            send(thief, rv.port(), b -> RendezvousCodec.encodeRegister(b, new RendezvousCodec.Register(ROOM)));
            assertNull(reply(thief), "a second address gets no answer for a live room");
            assertEquals(1, rv.refused);

            send(joiner, rv.port(), b -> RendezvousCodec.encodeLookup(b, new RendezvousCodec.Lookup(ROOM)));
            RendezvousCodec.Peer p = reply(joiner);
            assertEquals(RendezvousCodec.ROLE_HOST, p.role());
            assertEquals(new InetSocketAddress(InetAddress.getLoopbackAddress(), host.getLocalPort()), p.address());

            send(host, rv.port(), b -> RendezvousCodec.encodeRegister(b, new RendezvousCodec.Register(ROOM)));
            for (RendezvousCodec.Peer r; (r = reply(host)) != null; ) { /* drain the JOINER notice and the REGISTER ack */ }
            assertEquals(1, rv.refused, "the owner's own refresh is accepted, not refused");
        }
    }

    @Test void theTicketTableIsCapped() throws Exception {
        try (RendezvousServer rv = new RendezvousServer(0); DatagramSocket host = client(); DatagramSocket joiner = client()) {
            rv.maxTickets = 2;
            rv.start();
            send(host, rv.port(), b -> RendezvousCodec.encodeRegister(b, new RendezvousCodec.Register(ROOM)));
            reply(host);
            for (int i = 0; i < 2; i++) {
                send(joiner, rv.port(), b -> RendezvousCodec.encodeLookup(b, new RendezvousCodec.Lookup(ROOM)));
                assertEquals(RendezvousCodec.ROLE_HOST, reply(joiner).role());
            }
            send(joiner, rv.port(), b -> RendezvousCodec.encodeLookup(b, new RendezvousCodec.Lookup(ROOM)));
            assertEquals(RendezvousCodec.ROLE_NOT_FOUND, reply(joiner).role(), "full table: no new ticket");
        }
    }
}
