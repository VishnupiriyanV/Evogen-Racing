package evogen.common.game.race;

/** Input bitmask carried in INPUT_CMD (1 byte). Same bits are used by every realtime minigame. */
public final class Buttons {
    private Buttons() {}
    public static final int THROTTLE = 1;      // W / Up
    public static final int BRAKE    = 1 << 1; // S / Down (brake, then reverse)
    public static final int LEFT     = 1 << 2; // A / Left  (counter-clockwise)
    public static final int RIGHT    = 1 << 3; // D / Right (clockwise)
    public static final int ACTION   = 1 << 4; // Space (unused in Neon Race; dash in King of the Hill)
}
