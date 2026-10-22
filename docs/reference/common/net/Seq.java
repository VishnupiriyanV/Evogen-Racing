package evogen.common.net;

/**
 * 16-bit sequence-number arithmetic that survives wraparound at 65535 -> 0.
 * Sequence numbers are ALWAYS held in an int (0..65535), written as 2 bytes on the wire,
 * and masked with & 0xFFFF on read. Never store them in a Java short (it is signed).
 */
public final class Seq {
    private Seq() {}

    public static final int MASK = 0xFFFF;
    public static final int HALF = 32768;

    /** True if a is more recent than b, tolerating wraparound. */
    public static boolean isMoreRecent(int a, int b) {
        a &= MASK;
        b &= MASK;
        return ((a > b) && (a - b <= HALF)) || ((b > a) && (b - a > HALF));
    }

    /** Signed distance a - b, in the range -32767..32768. diff(1, 65535) == 2. */
    public static int diff(int a, int b) {
        int d = ((a & MASK) - (b & MASK)) & MASK;
        return d > HALF ? d - 65536 : d;
    }

    public static int next(int s) { return (s + 1) & MASK; }
}
