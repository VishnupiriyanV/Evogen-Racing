package evogen.common.net;

import java.nio.ByteBuffer;

/**
 * The fixed 12-byte packet header, big-endian.
 *
 *  byte 0      PROTO     constant 0xA7 (rejects stray traffic)
 *  byte 1      FLAGS     bit0 RELIABLE, bit1 ORDERED, bit2 FRAG, bit3 FRAG_LAST, bit4 DELTA
 *  byte 2      TYPE      MsgType code
 *  byte 3      CHAN      0 control, 1 session, 2 turn, 3 realtime
 *  bytes 4-5   SEQ       u16, this packet's sequence number
 *  bytes 6-7   ACK       u16, newest sequence number received from the peer
 *  bytes 8-11  ACK_BITS  u32, bit i set => (ACK - 1 - i) was also received
 *
 * Mutable on purpose: one instance is reused per connection so the hot path allocates nothing.
 */
public final class Header {
    public static final int SIZE = 12;
    public static final int PROTO = 0xA7;

    public static final int F_RELIABLE = 1;
    public static final int F_ORDERED = 1 << 1;
    public static final int F_FRAG = 1 << 2;
    public static final int F_FRAG_LAST = 1 << 3;
    public static final int F_DELTA = 1 << 4;

    public int flags;
    public int type;
    public int channel;
    public int seq;
    public int ack;
    public int ackBits;

    /** Writes 12 bytes at the buffer's current position (relative put). */
    public void write(ByteBuffer b) {
        b.put((byte) PROTO);
        b.put((byte) flags);
        b.put((byte) type);
        b.put((byte) channel);
        b.putShort((short) seq);
        b.putShort((short) ack);
        b.putInt(ackBits);
    }

    /** Reads 12 bytes (relative get). Returns false if too short or PROTO mismatch. */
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
