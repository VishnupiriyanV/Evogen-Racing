package evogen.common.net;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import javax.crypto.Mac;
import javax.crypto.ShortBufferException;
import javax.crypto.spec.SecretKeySpec;

/**
 * HMAC-SHA256 truncated to 8 bytes over header + payload (E-NET-8). One instance per connection and
 * thread: the {@link Mac} and the 32-byte output are preallocated, so signing and verifying a packet
 * allocate nothing. The tag only proves the sender knows the per-seat session key from WELCOME; it
 * does not hide anything (no encryption).
 */
public final class PacketAuth {
    public static final int TAG_BYTES = 8;
    public static final int KEY_BYTES = 16;
    public static final int COOKIE_BYTES = 16;
    private static final String ALGORITHM = "HmacSHA256";
    private static final int FULL_BYTES = 32;

    private final Mac mac;
    private final byte[] full = new byte[FULL_BYTES];

    public long signed, verified, failures;

    public PacketAuth(byte[] key) {
        try {
            mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    /** Key from WELCOME's two u64 halves. */
    public static byte[] key(long hi, long lo) {
        byte[] k = new byte[KEY_BYTES];
        ByteBuffer.wrap(k).putLong(hi).putLong(lo);
        return k;
    }

    /** Appends the tag of bytes [0, position) at position; the buffer must have room for it. */
    public void sign(ByteBuffer packet) {
        int end = packet.position();
        compute(packet, 0, end);
        packet.put(full, 0, TAG_BYTES);
        signed++;
    }

    /** True if the last 8 bytes of [start, start + len) are the tag of the bytes before them. */
    public boolean verify(ByteBuffer packet, int start, int len) {
        if (len < Header.SIZE + TAG_BYTES) { failures++; return false; }
        int dataLen = len - TAG_BYTES;
        compute(packet, start, dataLen);
        int diff = 0;
        for (int i = 0; i < TAG_BYTES; i++) diff |= full[i] ^ packet.get(start + dataLen + i);
        if (diff != 0) { failures++; return false; }
        verified++;
        return true;
    }

    private void compute(ByteBuffer packet, int start, int len) {
        int pos = packet.position(), lim = packet.limit();
        packet.limit(start + len).position(start);
        mac.update(packet);
        packet.limit(lim).position(pos);
        try {
            mac.doFinal(full, 0);
        } catch (ShortBufferException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Stateless challenge cookie (server side): HMAC(secret, address ‖ token ‖ window), first 16 bytes. */
    public static final class Cookies {
        public static final long WINDOW_NS = 10_000_000_000L;
        private final Mac mac;
        private final byte[] full = new byte[FULL_BYTES];
        private final ByteBuffer input = ByteBuffer.allocate(64);

        public Cookies(byte[] secret) {
            try {
                mac = Mac.getInstance(ALGORITHM);
                mac.init(new SecretKeySpec(secret, ALGORITHM));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("HMAC-SHA256 unavailable", e);
            }
        }

        /** Writes the cookie for this address/token in the window of {@code nowNs} into out[off..off+16). */
        public void cookie(byte[] address, int port, long token, long nowNs, byte[] out, int off) {
            compute(address, port, token, Math.floorDiv(nowNs, WINDOW_NS));
            System.arraycopy(full, 0, out, off, COOKIE_BYTES);
        }

        /** Valid for the current window and the one before, so a cookie lives 10–20 s. */
        public boolean check(byte[] address, int port, long token, long nowNs, byte[] cookie, int off) {
            long window = Math.floorDiv(nowNs, WINDOW_NS);
            return matches(address, port, token, window, cookie, off) || matches(address, port, token, window - 1, cookie, off);
        }

        private boolean matches(byte[] address, int port, long token, long window, byte[] cookie, int off) {
            compute(address, port, token, window);
            int diff = 0;
            for (int i = 0; i < COOKIE_BYTES; i++) diff |= full[i] ^ cookie[off + i];
            return diff == 0;
        }

        private void compute(byte[] address, int port, long token, long window) {
            input.clear();
            input.put(address).putShort((short) port).putInt((int) token).putLong(window).flip();
            mac.update(input);
            try {
                mac.doFinal(full, 0);
            } catch (ShortBufferException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
