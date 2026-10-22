package evogen.common.net;

public final class AckTracker {
    public static final int NEW = 0;
    public static final int NEW_OUT_OF_ORDER = 1;
    public static final int DUPLICATE = 2;
    public static final int TOO_OLD = 3;

    private boolean any;
    private int latest;
    private int bits;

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
            int shift = Seq.diff(seq, latest);
            if (shift >= 33) bits = 0;
            else if (shift == 32) bits = 1 << 31;
            else bits = (bits << shift) | (1 << (shift - 1));
            latest = seq;
            return NEW;
        }
        int d = Seq.diff(latest, seq);
        if (d > 32) return TOO_OLD;
        int bit = 1 << (d - 1);
        if ((bits & bit) != 0) return DUPLICATE;
        bits |= bit;
        return NEW_OUT_OF_ORDER;
    }

    public int ack() { return any ? latest : 0xFFFF; }

    public int ackBits() { return any ? bits : 0; }

    public static int decode(int ack, int ackBits, int[] out) {
        int n = 0;
        out[n++] = ack & Seq.MASK;
        for (int i = 0; i < 32; i++) {
            if ((ackBits & (1 << i)) != 0) out[n++] = (ack - 1 - i) & Seq.MASK;
        }
        return n;
    }
}
