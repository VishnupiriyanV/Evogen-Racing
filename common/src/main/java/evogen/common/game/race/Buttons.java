package evogen.common.game.race;

/**
 * One tick of driver input as an int.
 *
 * <pre>
 * bits 0-4   THROTTLE, BRAKE, LEFT, RIGHT, ACTION   the digital buttons
 * bit  5     unused on input (a replay stores DRS_ALLOWED here)
 * bit  6     ANALOG: the levels below are valid and the sim reads them instead of bits 0-3
 * bits 8-11  throttle level 0..{@link #PEDAL_FULL}
 * bits 12-15 brake level 0..{@link #PEDAL_FULL}
 * bits 16-23 steer level -{@link #STEER_FULL}..{@link #STEER_FULL} (two's complement, + = left)
 * </pre>
 * A digital input reads as the full level of each pressed button, so a keyboard, a bot or an old replay
 * steps exactly as before. {@link #analog} always sets the digital bits that match its levels (brake lights,
 * the input audit and the bots read only those).
 */
public final class Buttons {
    private Buttons() {}
    public static final int THROTTLE = 1;
    public static final int BRAKE    = 1 << 1;
    public static final int LEFT     = 1 << 2;
    public static final int RIGHT    = 1 << 3;
    public static final int ACTION   = 1 << 4;
    public static final int ANALOG   = 1 << 6;
    /** Box this lap (the tyre rule): the car is marked to pit and the autopilot takes it in at the pit entry. */
    public static final int PIT      = 1 << 7;

    /** The digital buttons. */
    public static final int DIGITAL_BITS = THROTTLE | BRAKE | LEFT | RIGHT | ACTION | PIT;
    public static final int PEDAL_FULL = 15;
    public static final int STEER_FULL = 127;
    private static final int THROTTLE_SHIFT = 8, BRAKE_SHIFT = 12, STEER_SHIFT = 16;
    private static final int PEDAL_MASK = 0xF, STEER_MASK = 0xFF;
    /** Bits 8-23: the two levels bytes as they go on the wire after the buttons byte. */
    public static final int LEVEL_BITS = 0xFFFF00;

    /** An analog input; levels are clamped, the digital bits are derived from them, {@code action} is DRS. */
    public static int analog(int throttle, int brake, int steer, boolean action) {
        int t = clamp(throttle, 0, PEDAL_FULL), b = clamp(brake, 0, PEDAL_FULL), s = clamp(steer, -STEER_FULL, STEER_FULL);
        int bits = ANALOG | (action ? ACTION : 0);
        if (t > 0) bits |= THROTTLE;
        if (b > 0) bits |= BRAKE;
        if (s > 0) bits |= LEFT;
        if (s < 0) bits |= RIGHT;
        return bits | t << THROTTLE_SHIFT | b << BRAKE_SHIFT | (s & STEER_MASK) << STEER_SHIFT;
    }

    public static boolean isAnalog(int in) { return (in & ANALOG) != 0; }

    /** Throttle level 0..PEDAL_FULL. */
    public static int throttle(int in) {
        if (isAnalog(in)) return (in >> THROTTLE_SHIFT) & PEDAL_MASK;
        return (in & THROTTLE) != 0 ? PEDAL_FULL : 0;
    }

    /** Brake level 0..PEDAL_FULL. */
    public static int brake(int in) {
        if (isAnalog(in)) return (in >> BRAKE_SHIFT) & PEDAL_MASK;
        return (in & BRAKE) != 0 ? PEDAL_FULL : 0;
    }

    /** Steer level -STEER_FULL..STEER_FULL, + = left; both arrow keys cancel as before. */
    public static int steer(int in) {
        if (isAnalog(in)) return Math.max(-STEER_FULL, (byte) (in >> STEER_SHIFT));
        return ((in & LEFT) != 0 ? STEER_FULL : 0) - ((in & RIGHT) != 0 ? STEER_FULL : 0);
    }

    /**
     * What a server accepts from the wire: the digital bits, and for an analog input its levels re-encoded
     * (so the digital bits always agree with them and -128 steer reads as -127). Anything else is dropped.
     */
    public static int sanitize(int in) {
        if (!isAnalog(in)) return in & DIGITAL_BITS;
        return analog(throttle(in), brake(in), steer(in), (in & ACTION) != 0) | (in & PIT);
    }

    /**
     * Two sources driving one car (keyboard and pad): plain buttons OR together as before; once either is
     * analog, each pedal takes the deeper press and the steering adds up (opposite directions cancel).
     */
    public static int merge(int a, int b) {
        if (!isAnalog(a) && !isAnalog(b)) return a | b;
        return analog(Math.max(throttle(a), throttle(b)), Math.max(brake(a), brake(b)), steer(a) + steer(b),
                ((a | b) & ACTION) != 0) | ((a | b) & PIT);
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
