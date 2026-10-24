package evogen.common.net;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PacketAuthTest {
    private static final byte[] KEY = PacketAuth.key(0x0123456789ABCDEFL, 0x0FEDCBA987654321L);

    private static ByteBuffer signedPacket(PacketAuth auth, int payload) {
        ByteBuffer b = ByteBuffer.allocate(Connection.MAX_PACKET);
        Header h = new Header();
        h.flags = Header.F_AUTH;
        h.type = MsgType.SNAPSHOT;
        h.channel = Connection.CH_REALTIME;
        h.seq = 1234;
        h.ack = 77;
        h.ackBits = 0xF0F0F0F0;
        h.write(b);
        for (int i = 0; i < payload; i++) b.put((byte) (i * 31));
        auth.sign(b);
        b.flip();
        return b;
    }

    @Test void everyFlippedBitFailsVerification() {
        PacketAuth signer = new PacketAuth(KEY), checker = new PacketAuth(KEY);
        ByteBuffer pkt = signedPacket(signer, 40);
        int len = pkt.remaining();
        assertEquals(Header.SIZE + 40 + PacketAuth.TAG_BYTES, len);
        assertTrue(checker.verify(pkt, 0, len));
        for (int bit = 0; bit < len * 8; bit++) {
            pkt.put(bit / 8, (byte) (pkt.get(bit / 8) ^ (1 << (bit % 8))));
            assertFalse(checker.verify(pkt, 0, len), "bit " + bit + " flipped");
            pkt.put(bit / 8, (byte) (pkt.get(bit / 8) ^ (1 << (bit % 8))));
        }
        assertTrue(checker.verify(pkt, 0, len), "restored packet verifies again");
        assertFalse(new PacketAuth(PacketAuth.key(1, 2)).verify(pkt, 0, len), "another seat's key fails");
    }

    @Test void connectionsDropTamperedAndUntaggedPackets() {
        List<byte[]> wire = new ArrayList<>();
        List<Integer> got = new ArrayList<>();
        Connection a = new Connection(p -> { byte[] d = new byte[p.remaining()]; p.get(d); wire.add(d); }, (ch, t, body) -> got.add(body.getInt()), 0);
        Connection b = new Connection(p -> { }, (ch, t, body) -> got.add(body.getInt()), 0);
        a.setAuth(new PacketAuth(KEY));
        b.setAuth(new PacketAuth(KEY));
        ByteBuffer body = ByteBuffer.allocate(4);
        for (int i = 0; i < 3; i++) { body.clear(); body.putInt(i).flip(); a.sendUnreliable(0x31, body, i, 0); }
        assertTrue((wire.get(0)[1] & Header.F_AUTH) != 0, "AUTH flag set");
        wire.get(1)[Header.SIZE + 2] ^= 0x10;
        for (byte[] d : wire) b.onPacket(ByteBuffer.wrap(d), 0);
        assertEquals(List.of(0, 2), got, "the tampered packet is dropped, the others delivered");
        assertEquals(1, b.authFailures);

        Connection plain = new Connection(p -> { byte[] d = new byte[p.remaining()]; p.get(d); wire.add(d); }, (ch, t, x) -> { }, 0);
        wire.clear();
        body.clear();
        body.putInt(9).flip();
        plain.sendUnreliable(0x31, body, 0, 0);
        b.onPacket(ByteBuffer.wrap(wire.get(0)), 0);
        assertEquals(2, b.authFailures, "a packet without a tag is dropped");
        assertEquals(List.of(0, 2), got);
    }

    @Test void cookiesBindAddressTokenAndTime() {
        PacketAuth.Cookies jar = new PacketAuth.Cookies(new byte[32]);
        byte[] ipA = {127, 0, 0, 1}, ipB = {127, 0, 0, 2};
        byte[] c = new byte[16];
        long t = 5 * PacketAuth.Cookies.WINDOW_NS + 1;
        jar.cookie(ipA, 5000, 42, t, c, 0);
        assertTrue(jar.check(ipA, 5000, 42, t, c, 0));
        assertTrue(jar.check(ipA, 5000, 42, t + PacketAuth.Cookies.WINDOW_NS, c, 0), "still valid in the next window");
        assertFalse(jar.check(ipA, 5000, 42, t + 2 * PacketAuth.Cookies.WINDOW_NS, c, 0), "expired after two windows");
        assertFalse(jar.check(ipB, 5000, 42, t, c, 0), "another address");
        assertFalse(jar.check(ipA, 5001, 42, t, c, 0), "another port");
        assertFalse(jar.check(ipA, 5000, 43, t, c, 0), "another token");
        assertFalse(jar.check(ipA, 5000, 42, t, new byte[16], 0), "the all-zero first-try cookie");
    }

    @Test void costPerPacket() {
        PacketAuth auth = new PacketAuth(KEY);
        int payload = 210 - Header.SIZE - PacketAuth.TAG_BYTES;
        ByteBuffer b = ByteBuffer.allocateDirect(Connection.MAX_PACKET);
        int n = 200_000;
        for (int round = 0; round < 2; round++) {   // the first round warms the JIT
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) {
                b.clear();
                b.position(Header.SIZE + payload);
                auth.sign(b);
                b.flip();
                if (!auth.verify(b, 0, b.remaining())) fail();
            }
            long ns = System.nanoTime() - t0;
            if (round == 1) {
                System.out.printf("  HMAC-SHA256/64 sign + verify of a 210-byte packet: %.2f us; +8 B = %.1f %% of a 210-byte 16-car snapshot%n",
                        ns / 1000.0 / n, 800.0 / 210);
            }
        }
    }
}
