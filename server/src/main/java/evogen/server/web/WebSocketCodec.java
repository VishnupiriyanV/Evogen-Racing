package evogen.server.web;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/** RFC 6455 by hand: the opening-handshake accept key and frame encoding/decoding. No libraries. */
public final class WebSocketCodec {
    /** RFC 6455 §1.3: appended to the client's key before hashing. */
    public static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    public static final int OP_CONTINUATION = 0x0, OP_TEXT = 0x1, OP_BINARY = 0x2, OP_CLOSE = 0x8, OP_PING = 0x9, OP_PONG = 0xA;
    private static final int FIN = 0x80, MASK = 0x80, OPCODE_BITS = 0x0F, LEN_BITS = 0x7F;
    private static final int LEN_16 = 126, LEN_64 = 127, MAX_SHORT_LEN = 125, MAX_U16 = 0xFFFF;
    /** Spectators only send control frames; anything bigger is a misbehaving client. */
    public static final int MAX_INCOMING = 64 * 1024;

    private WebSocketCodec() {}

    public record Frame(boolean fin, int opcode, byte[] payload) {}

    /** Sec-WebSocket-Accept = base64(SHA-1(key + GUID)). */
    public static String acceptKey(String clientKey) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha1.digest((clientKey.trim() + GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is required by every JDK", e);
        }
    }

    /** One unmasked, final frame (servers never mask, §5.1). */
    public static byte[] encode(int opcode, byte[] payload) {
        int n = payload.length;
        int header = n <= MAX_SHORT_LEN ? 2 : n <= MAX_U16 ? 4 : 10;
        byte[] out = new byte[header + n];
        out[0] = (byte) (FIN | (opcode & OPCODE_BITS));
        if (n <= MAX_SHORT_LEN) {
            out[1] = (byte) n;
        } else if (n <= MAX_U16) {
            out[1] = (byte) LEN_16;
            out[2] = (byte) (n >>> 8);
            out[3] = (byte) n;
        } else {
            out[1] = (byte) LEN_64;
            long len = n;
            for (int i = 0; i < 8; i++) out[2 + i] = (byte) (len >>> (56 - 8 * i));
        }
        System.arraycopy(payload, 0, out, header, n);
        return out;
    }

    public static byte[] text(String s) {
        return encode(OP_TEXT, s.getBytes(StandardCharsets.UTF_8));
    }

    /** Reads one frame, unmasking a client frame; throws on EOF or a frame over {@link #MAX_INCOMING}. */
    public static Frame read(InputStream in) throws IOException {
        int b0 = readByte(in), b1 = readByte(in);
        boolean fin = (b0 & FIN) != 0;
        int opcode = b0 & OPCODE_BITS;
        boolean masked = (b1 & MASK) != 0;
        long len = b1 & LEN_BITS;
        if (len == LEN_16) {
            len = ((long) readByte(in) << 8) | readByte(in);
        } else if (len == LEN_64) {
            len = 0;
            for (int i = 0; i < 8; i++) len = (len << 8) | readByte(in);
        }
        if (len < 0 || len > MAX_INCOMING) throw new IOException("frame too large: " + len);
        byte[] mask = new byte[4];
        if (masked) readFully(in, mask);
        byte[] payload = new byte[(int) len];
        readFully(in, payload);
        if (masked) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
        return new Frame(fin, opcode, payload);
    }

    /** A masked client frame, for tests (§5.3). */
    static byte[] encodeMasked(int opcode, byte[] payload, byte[] mask) {
        byte[] plain = encode(opcode, payload);
        int header = plain.length - payload.length;
        byte[] out = new byte[plain.length + 4];
        System.arraycopy(plain, 0, out, 0, header);
        out[1] |= (byte) MASK;
        System.arraycopy(mask, 0, out, header, 4);
        for (int i = 0; i < payload.length; i++) out[header + 4 + i] = (byte) (payload[i] ^ mask[i & 3]);
        return out;
    }

    private static int readByte(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b & 0xFF;
    }

    private static void readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int r = in.read(buf, off, buf.length - off);
            if (r < 0) throw new EOFException();
            off += r;
        }
    }
}
