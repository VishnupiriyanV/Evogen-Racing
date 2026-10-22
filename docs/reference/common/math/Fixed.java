package evogen.common.math;

/**
 * Q16.16 fixed-point helpers. A Q16.16 value is an int where 65536 == 1.0.
 * Rules: NO float/double in this package. Multiply through long. Never accumulate floats.
 */
public final class Fixed {
    private Fixed() {}

    public static final int ONE = 1 << 16;
    public static final int HALF = 1 << 15;

    /** Integer pixels -> Q16.16. */
    public static int fromInt(int v) { return v << 16; }

    /** Q16.16 -> integer pixels, rounding toward negative infinity (floor). */
    public static int toIntFloor(int q) { return q >> 16; }

    /** Q16.16 * Q16.16 -> Q16.16 (floor). */
    public static int mul(int a, int b) { return (int) (((long) a * (long) b) >> 16); }

    /** Q16.16 / Q16.16 -> Q16.16 (truncates toward zero). b must not be 0. */
    public static int div(int a, int b) { return (int) (((long) a << 16) / b); }

    /** Moves v toward 0 by step (step >= 0) without overshooting. */
    public static int approachZero(int v, int step) {
        if (v > 0) return Math.max(0, v - step);
        if (v < 0) return Math.min(0, v + step);
        return 0;
    }

    public static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
