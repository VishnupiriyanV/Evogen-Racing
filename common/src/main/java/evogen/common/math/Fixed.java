package evogen.common.math;

public final class Fixed {
    private Fixed() {}

    public static final int ONE = 1 << 16;
    public static final int HALF = 1 << 15;

    public static int fromInt(int v) { return v << 16; }

    public static int toIntFloor(int q) { return q >> 16; }

    public static int mul(int a, int b) { return (int) (((long) a * (long) b) >> 16); }

    public static int div(int a, int b) { return (int) (((long) a << 16) / b); }

    public static int approachZero(int v, int step) {
        if (v > 0) return Math.max(0, v - step);
        if (v < 0) return Math.min(0, v + step);
        return 0;
    }

    public static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
