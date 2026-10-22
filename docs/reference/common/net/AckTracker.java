package evogen.common.net;

/**
 * Remembers which of the peer's packets we have received, so every outgoing packet can
 * piggyback ACK + ACK_BITS (33 acknowledgements per packet). Pure logic, no sockets.
 */
public final class AckTracker {
    public static final int NEW = 0;
    public static final int NEW_OUT_OF_ORDER = 1;
    public static final int DUPLICATE = 2;
    public static final int TOO_OLD = 3;   // more than 32 behind newest: cannot tell; caller may still process

    private boolean any;
    private int latest;
    private int bits;   // bit i => (latest - 1 - i) received

    /** Record an incoming sequence number. Returns NEW, NEW_OUT_OF_ORDER, DUPLICATE or TOO_OLD. */
    public int onReceive(int seq) {
        seq &= Seq.MASK;
        if (!any) {
            any = true;
            latest = seq;
            bits = 0;
            return NEW;
        }
        if (seq == latest) return DUPLICATE;
        if (Seq.isMoreRecent(seq, latest)) {
            int shift = Seq.diff(seq, latest);          // 1..32768
            if (shift >= 33) bits = 0;                  // old latest falls outside the window
            else if (shift == 32) bits = 1 << 31;       // Java: x << 32 == x, so special-case it
            else bits = (bits << shift) | (1 << (shift - 1));
            latest = seq;
            return NEW;
        }
        int d = Seq.diff(latest, seq);                  // 1..32767
        if (d > 32) return TOO_OLD;
        int bit = 1 << (d - 1);
        if ((bits & bit) != 0) return DUPLICATE;
        bits |= bit;
        return NEW_OUT_OF_ORDER;
    }

    /** Value for the ACK header field. 0xFFFF before anything was received (never a real seq early on). */
    public int ack() { return any ? latest : 0xFFFF; }

    /** Value for the ACK_BITS header field. */
    public int ackBits() { return any ? bits : 0; }

    /**
     * Expands an (ack, ackBits) pair into the list of acknowledged sequence numbers.
     * @param out array of length >= 33
     * @return how many entries were written
     */
    public static int decode(int ack, int ackBits, int[] out) {
        int n = 0;
        out[n++] = ack & Seq.MASK;
        for (int i = 0; i < 32; i++) {
            if ((ackBits & (1 << i)) != 0) out[n++] = (ack - 1 - i) & Seq.MASK;
        }
        return n;
    }
}
