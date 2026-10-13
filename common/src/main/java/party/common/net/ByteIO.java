package party.common.net;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** Unsigned reads/writes and str8 strings on top of a big-endian ByteBuffer. */
public final class ByteIO {
    /** Longest str8 on the wire (docs/03). */
    public static final int MAX_STRING_BYTES = 32;

    private ByteIO() {}

    public static void putU8(ByteBuffer b, int v) { b.put((byte) v); }
    public static int getU8(ByteBuffer b) { return b.get() & 0xFF; }

    public static void putU16(ByteBuffer b, int v) { b.putShort((short) v); }
    public static int getU16(ByteBuffer b) { return b.getShort() & 0xFFFF; }

    public static void putI16(ByteBuffer b, int v) { b.putShort((short) v); }
    public static int getI16(ByteBuffer b) { return b.getShort(); }

    public static void putU32(ByteBuffer b, long v) { b.putInt((int) v); }
    public static long getU32(ByteBuffer b) { return b.getInt() & 0xFFFFFFFFL; }

    /**
     * Writes u8 length + UTF-8 bytes. Strings longer than maxBytes are cut at a character
     * boundary, so the receiver never sees half a multi-byte character.
     */
    public static void putString(ByteBuffer b, String s, int maxBytes) {
        byte[] utf8 = s.getBytes(StandardCharsets.UTF_8);
        int len = Math.min(utf8.length, Math.min(maxBytes, 255));
        // back off while the cut lands on a continuation byte (10xxxxxx)
        while (len > 0 && len < utf8.length && (utf8[len] & 0xC0) == 0x80) len--;
        putU8(b, len);
        b.put(utf8, 0, len);
    }

    public static String getString(ByteBuffer b) {
        int len = getU8(b);
        byte[] utf8 = new byte[len];
        b.get(utf8);
        return new String(utf8, StandardCharsets.UTF_8);
    }
}
