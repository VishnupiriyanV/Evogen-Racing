package evogen.common.net;

public final class Seq {
    private Seq() {}

    public static final int MASK = 0xFFFF;
    public static final int HALF = 32768;

    public static boolean isMoreRecent(int a, int b) {
        a &= MASK;
        b &= MASK;
        return ((a > b) && (a - b <= HALF)) || ((b > a) && (b - a > HALF));
    }

    public static int diff(int a, int b) {
        int d = ((a & MASK) - (b & MASK)) & MASK;
        return d > HALF ? d - 65536 : d;
    }

    public static int next(int s) { return (s + 1) & MASK; }
}
