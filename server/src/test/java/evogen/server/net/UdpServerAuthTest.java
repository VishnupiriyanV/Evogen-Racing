package evogen.server.net;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import evogen.common.game.SessionCodec;
import evogen.common.net.ConditionerProfile;
import evogen.common.net.Connection;
import evogen.common.net.Header;
import evogen.common.net.MsgType;
import evogen.common.net.PacketAuth;
import static org.junit.jupiter.api.Assertions.*;

/** E-NET-8: the challenge handshake on a real loopback socket. */
class UdpServerAuthTest {
    private static final long TOKEN = 42;
    private static final byte[] KEY = PacketAuth.key(7, 8);
    private static final long WAIT_NS = 2_000_000_000L;

    private static final class Handler implements UdpServer.Handler {
        @Override public boolean acceptsToken(long token, int playerId) { return token == TOKEN && playerId == 0; }
        @Override public void onMessage(int playerId, int channel, int type, ByteBuffer body) { }
        @Override public void onPacketAcked(int playerId, int tag) { }
        @Override public void onTimeout(int playerId) { }
        @Override public byte[] sessionKey(int playerId) { return KEY; }
    }

    /** A client Connection's first JOIN_REQ packet, as bytes. */
    private static byte[] joinPacket(int firstSeq, long cookieHi, long cookieLo) {
        List<byte[]> out = new ArrayList<>();
        Connection c = new Connection(p -> { byte[] d = new byte[p.remaining()]; p.get(d); out.add(d); }, (ch, t, b) -> { }, 0);
        c.startAtSeq(firstSeq);
        c.setAuth(new PacketAuth(KEY));
        ByteBuffer b = ByteBuffer.allocate(SessionCodec.JOIN_REQ_BYTES);
        SessionCodec.encodeJoinReq(b, new SessionCodec.JoinReq(TOKEN, 0, cookieHi, cookieLo));
        c.sendReliable(Connection.CH_CONTROL, MsgType.JOIN_REQ, b.array(), 0, b.position());
        c.pollOutgoing(0);
        return out.get(0);
    }

    private static DatagramChannel client() throws IOException {
        DatagramChannel ch = DatagramChannel.open();
        ch.bind(new InetSocketAddress("127.0.0.1", 0));
        ch.configureBlocking(false);
        return ch;
    }

    private static void send(DatagramChannel from, UdpServer server, byte[] data) throws IOException {
        long before = server.challengesSent + server.authFailures + server.droppedUnknown;
        boolean hadPeer = server.address(0) != null;
        from.send(ByteBuffer.wrap(data), new InetSocketAddress("127.0.0.1", server.port()));
        long deadline = System.nanoTime() + WAIT_NS;
        while (System.nanoTime() < deadline) {
            server.select(10);
            server.receiveAll(System.nanoTime());
            if (server.challengesSent + server.authFailures + server.droppedUnknown > before
                    || (!hadPeer && server.address(0) != null)) return;
        }
        fail("server never processed the datagram");
    }

    private static SessionCodec.Challenge challenge(DatagramChannel ch) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(1500);
        long deadline = System.nanoTime() + WAIT_NS;
        while (System.nanoTime() < deadline) {
            b.clear();
            if (ch.receive(b) != null) {
                b.flip();
                assertEquals(Header.SIZE + SessionCodec.CHALLENGE_BYTES, b.remaining(), "CHALLENGE is 28 bytes");
                assertEquals(MsgType.CHALLENGE, b.get(2) & 0xFF);
                b.position(Header.SIZE);
                return SessionCodec.decodeChallenge(b);
            }
            LockSupport.parkNanos(1_000_000L);
        }
        return fail("no CHALLENGE");
    }

    @Test void onlyACookieForTheSendersOwnAddressCreatesAConnection() throws IOException {
        try (UdpServer server = new UdpServer(0, ConditionerProfile.PERFECT, 1);
             DatagramChannel a = client(); DatagramChannel b = client(); DatagramChannel c = client()) {
            server.setHandler(new Handler());

            byte[] first = joinPacket(0, 0, 0);
            send(a, server, first);
            assertNull(server.connection(0), "a zero cookie creates nothing");
            SessionCodec.Challenge ca = challenge(a);

            send(b, server, first);
            assertNull(server.connection(0), "replayed from another address: still nothing");
            SessionCodec.Challenge cb = challenge(b);
            assertNotEquals(ca, cb, "the cookie depends on the address");

            byte[] withCookie = joinPacket(1, ca.cookieHi(), ca.cookieLo());
            send(a, server, withCookie);
            assertNotNull(server.connection(0), "the right cookie from the right address joins");
            assertEquals(a.getLocalAddress(), server.address(0));

            long challenges = server.challengesSent;
            send(b, server, withCookie);
            assertEquals(a.getLocalAddress(), server.address(0), "a replay of the good JOIN_REQ from B does not steal the seat");
            assertEquals(challenges + 1, server.challengesSent, "B only gets a challenge");
            challenge(b);

            byte[] tampered = withCookie.clone();
            tampered[Header.SIZE + 2 + 4] ^= 1;   // the playerId byte
            send(c, server, tampered);
            assertEquals(1, server.droppedUnknown + server.authFailures, "a tampered JOIN_REQ is dropped");
            tampered = withCookie.clone();
            tampered[tampered.length - 12] ^= 1;   // a cookie byte: token and id still valid, the tag is not
            send(c, server, tampered);
            assertEquals(1, server.authFailures, "a flipped cookie bit fails the tag");
            assertEquals(a.getLocalAddress(), server.address(0));
        }
    }
}
