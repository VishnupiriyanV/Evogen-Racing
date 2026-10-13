package party.common.net;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ByteIOTest {
    @Test void unsignedEdgesRoundTrip() {
        ByteBuffer b = ByteBuffer.allocate(32);
        ByteIO.putU8(b, 255);
        ByteIO.putU8(b, 0);
        ByteIO.putU16(b, 65535);
        ByteIO.putI16(b, -32768);
        ByteIO.putI16(b, 32767);
        ByteIO.putU32(b, 0xFFFFFFFFL);
        ByteIO.putU32(b, 0x80000000L);
        b.flip();
        assertEquals(255, ByteIO.getU8(b));
        assertEquals(0, ByteIO.getU8(b));
        assertEquals(65535, ByteIO.getU16(b));
        assertEquals(-32768, ByteIO.getI16(b));
        assertEquals(32767, ByteIO.getI16(b));
        assertEquals(4294967295L, ByteIO.getU32(b));
        assertEquals(2147483648L, ByteIO.getU32(b));
        assertFalse(b.hasRemaining());
    }

    @Test void stringRoundTripsWhenItFits() {
        assertEquals("Ana", roundTrip("Ana", 16));
        assertEquals("", roundTrip("", 16));
        assertEquals("héllo", roundTrip("héllo", 16));
    }

    @Test void truncatesOnCharacterBoundary() {
        // "é" is 2 bytes: 5 of them = 10 bytes, a 7-byte limit keeps 3 (6 bytes), not 3.5
        assertEquals("ééé", roundTrip("ééééé", 7));
        // emoji is 4 bytes, so "ab" + emoji does not fit in 5
        assertEquals("ab", roundTrip("ab😀", 5));
        assertEquals("ab😀", roundTrip("ab😀", 6));
        assertEquals("abcdefghijklmnop", roundTrip("abcdefghijklmnopqrstuvwxyz", 16));
    }

    @Test void truncatedStringIsValidUtf8OnTheWire() {
        ByteBuffer b = ByteBuffer.allocate(64);
        ByteIO.putString(b, "日本語テキスト", 8); // 3-byte characters
        b.flip();
        int len = ByteIO.getU8(b);
        assertEquals(6, len);
        byte[] raw = new byte[len];
        b.get(raw);
        assertEquals("日本", new String(raw, StandardCharsets.UTF_8));
    }

    @Test void lengthNeverExceeds255() {
        ByteBuffer b = ByteBuffer.allocate(400);
        ByteIO.putString(b, "x".repeat(300), 1000);
        b.flip();
        assertEquals(255, ByteIO.getString(b).length());
    }

    private static String roundTrip(String s, int max) {
        ByteBuffer b = ByteBuffer.allocate(300);
        ByteIO.putString(b, s, max);
        b.flip();
        String r = ByteIO.getString(b);
        assertFalse(b.hasRemaining());
        return r;
    }
}
