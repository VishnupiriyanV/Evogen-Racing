package evogen.common.net;

import java.nio.ByteBuffer;

public final class Header {
    public static final int SIZE = 12;
    public static final int PROTO = 0xA7;

    public static final int F_RELIABLE = 1;
    public static final int F_ORDERED = 1 << 1;
    public static final int F_FRAG = 1 << 2;
    public static final int F_FRAG_LAST = 1 << 3;
    public static final int F_DELTA = 1 << 4;
    /** E-NET-8: the packet ends with an 8-byte HMAC-SHA256 tag (PacketAuth). */
    public static final int F_AUTH = 1 << 5;

    public int flags;
    public int type;
    public int channel;
    public int seq;
    public int ack;
    public int ackBits;

    public void write(ByteBuffer b) {
        b.put((byte) PROTO);
        b.put((byte) flags);
        b.put((byte) type);
        b.put((byte) channel);
        b.putShort((short) seq);
        b.putShort((short) ack);
        b.putInt(ackBits);
    }

    public boolean read(ByteBuffer b) {
        if (b.remaining() < SIZE) return false;
        int p = b.get() & 0xFF;
        if (p != PROTO) return false;
        flags = b.get() & 0xFF;
        type = b.get() & 0xFF;
        channel = b.get() & 0xFF;
        seq = b.getShort() & 0xFFFF;
        ack = b.getShort() & 0xFFFF;
        ackBits = b.getInt();
        return true;
    }
}
