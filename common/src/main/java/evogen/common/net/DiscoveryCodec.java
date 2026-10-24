package evogen.common.net;

import java.nio.ByteBuffer;

/**
 * E-NET-13 LAN discovery datagrams on UDP {@link Ports#DISCOVERY}, outside any game Connection:
 * {@code magic u8 (0xA7), type u8, payload}. A client broadcasts DISCOVER; every server answers the
 * sender with ANNOUNCE.
 */
public final class DiscoveryCodec {
    public static final int MAGIC = Header.PROTO;
    public static final int MAX_DATAGRAM = 64;
    public static final int NOT_DISCOVERY = -1;

    public record Discover(int proto) {}

    public record Announce(int tcpPort, int players, int maxPlayers, int phase, String hostName, int trackId) {}

    private DiscoveryCodec() {}

    /** The message type, positioned after the 2-byte prefix, or {@link #NOT_DISCOVERY}. */
    public static int readType(ByteBuffer b) {
        if (b.remaining() < 2 || (b.get() & 0xFF) != MAGIC) return NOT_DISCOVERY;
        int type = b.get() & 0xFF;
        return type == MsgType.DISCOVER || type == MsgType.ANNOUNCE ? type : NOT_DISCOVERY;
    }

    public static void encodeDiscover(ByteBuffer b, Discover m) {
        ByteIO.putU8(b, MAGIC);
        ByteIO.putU8(b, MsgType.DISCOVER);
        ByteIO.putU8(b, m.proto());
    }

    public static Discover decodeDiscover(ByteBuffer b) {
        return new Discover(ByteIO.getU8(b));
    }

    public static void encodeAnnounce(ByteBuffer b, Announce m) {
        ByteIO.putU8(b, MAGIC);
        ByteIO.putU8(b, MsgType.ANNOUNCE);
        ByteIO.putU16(b, m.tcpPort());
        ByteIO.putU8(b, m.players());
        ByteIO.putU8(b, m.maxPlayers());
        ByteIO.putU8(b, m.phase());
        ByteIO.putString(b, m.hostName(), ByteIO.MAX_STRING_BYTES);
        ByteIO.putU8(b, m.trackId());
    }

    public static Announce decodeAnnounce(ByteBuffer b) {
        return new Announce(ByteIO.getU16(b), ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getString(b), ByteIO.getU8(b));
    }
}
