package evogen.common.net;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;

/**
 * E-NET-12 rendezvous messages (RFC 5128 style hole punching). UDP datagrams are
 * {@code magic u8 (0xA7), type u8, payload}, outside any game Connection; the TCP relay's first frame
 * is a normal {@link TcpFrames} frame of type RELAY. Addresses: {@code family u8 (4|6), addr bytes[4|16], port u16}.
 */
public final class RendezvousCodec {
    public static final int MAGIC = Header.PROTO;
    public static final int MAX_DATAGRAM = 64;
    public static final int NOT_RENDEZVOUS = -1;

    public static final int ROLE_SELF = 0;      // REGISTER answered: this is your public address
    public static final int ROLE_HOST = 1;      // to a joiner: the host's public address
    public static final int ROLE_JOINER = 2;    // to the host: punch towards this joiner (the PUNCH notice)
    public static final int ROLE_NOT_FOUND = 3; // to a joiner: no such room

    public record Register(long room) {}
    public record Lookup(long room) {}
    public record Peer(int role, long ticket, InetSocketAddress address) {}
    public record Relay(long ticket, int role) {}

    /** Rooms are shown as 7 Crockford base32 characters (35 bits, the low 32 used). */
    public static final String ROOM_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    public static final int ROOM_CHARS = 7;

    private RendezvousCodec() {}

    public static String roomCode(long room) {
        char[] out = new char[ROOM_CHARS];
        long v = room;
        for (int i = ROOM_CHARS - 1; i >= 0; i--) {
            out[i] = ROOM_ALPHABET.charAt((int) (v & 31));
            v >>>= 5;
        }
        return new String(out);
    }

    public static long parseRoom(String code) {
        String c = code.trim().toUpperCase(java.util.Locale.ROOT);
        if (c.length() != ROOM_CHARS) throw new IllegalArgumentException("Not a room code: " + code);
        long v = 0;
        for (int i = 0; i < c.length(); i++) {
            char ch = c.charAt(i);
            if (ch == 'O') ch = '0';
            if (ch == 'I' || ch == 'L') ch = '1';
            int d = ROOM_ALPHABET.indexOf(ch);
            if (d < 0) throw new IllegalArgumentException("Not a room code: " + code);
            v = (v << 5) | d;
        }
        if (v > 0xFFFFFFFFL) throw new IllegalArgumentException("Not a room code: " + code);
        return v;
    }

    public static int readType(ByteBuffer b) {
        if (b.remaining() < 2 || (b.get() & 0xFF) != MAGIC) return NOT_RENDEZVOUS;
        int t = b.get() & 0xFF;
        return t == MsgType.RV_REGISTER || t == MsgType.RV_LOOKUP || t == MsgType.RV_PEER || t == MsgType.RV_PUNCH
                ? t : NOT_RENDEZVOUS;
    }

    private static void prefix(ByteBuffer b, int type) {
        ByteIO.putU8(b, MAGIC);
        ByteIO.putU8(b, type);
    }

    public static void encodeRegister(ByteBuffer b, Register m) { prefix(b, MsgType.RV_REGISTER); ByteIO.putU32(b, m.room()); }
    public static Register decodeRegister(ByteBuffer b) { return new Register(ByteIO.getU32(b)); }

    public static void encodeLookup(ByteBuffer b, Lookup m) { prefix(b, MsgType.RV_LOOKUP); ByteIO.putU32(b, m.room()); }
    public static Lookup decodeLookup(ByteBuffer b) { return new Lookup(ByteIO.getU32(b)); }

    public static void encodePeer(ByteBuffer b, Peer m) {
        prefix(b, MsgType.RV_PEER);
        ByteIO.putU8(b, m.role());
        ByteIO.putU32(b, m.ticket());
        putAddress(b, m.address());
    }

    public static Peer decodePeer(ByteBuffer b) {
        return new Peer(ByteIO.getU8(b), ByteIO.getU32(b), getAddress(b));
    }

    /** The 2-byte hole-punching datagram: it only exists to open the sender's NAT towards the peer. */
    public static void encodePunch(ByteBuffer b) { prefix(b, MsgType.RV_PUNCH); }

    public static boolean isPunch(byte[] data, int len) {
        return len == 2 && (data[0] & 0xFF) == MAGIC && (data[1] & 0xFF) == MsgType.RV_PUNCH;
    }

    /** Body of the TCP RELAY frame. */
    public static void encodeRelay(ByteBuffer b, Relay m) {
        ByteIO.putU32(b, m.ticket());
        ByteIO.putU8(b, m.role());
    }

    public static Relay decodeRelay(ByteBuffer b) { return new Relay(ByteIO.getU32(b), ByteIO.getU8(b)); }

    public static void putAddress(ByteBuffer b, InetSocketAddress a) {
        byte[] ip = a == null ? new byte[4] : a.getAddress().getAddress();
        ByteIO.putU8(b, ip.length == 4 ? 4 : 6);
        b.put(ip);
        ByteIO.putU16(b, a == null ? 0 : a.getPort());
    }

    public static InetSocketAddress getAddress(ByteBuffer b) {
        int family = ByteIO.getU8(b);
        if (family != 4 && family != 6) throw new IllegalArgumentException("bad address family " + family);
        byte[] ip = new byte[family == 4 ? 4 : 16];
        b.get(ip);
        int port = ByteIO.getU16(b);
        try {
            return new InetSocketAddress(InetAddress.getByAddress(ip), port);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
