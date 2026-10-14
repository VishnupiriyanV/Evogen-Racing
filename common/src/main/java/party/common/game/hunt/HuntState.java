package party.common.game.hunt;

/**
 * One player in Shadow Hunt: position in Q16.16 pixels (y-up) and facing as a binary angle.
 * Mutable so the server and the predictor allocate nothing per tick.
 */
public final class HuntState {
    public int x, y;
    public int heading;
    /** Tagged hiders become ghosts: they float through walls and can no longer be tagged. */
    public boolean ghost;

    public HuntState set(int px, int py, int headingAngle) {
        x = px << 16;
        y = py << 16;
        heading = headingAngle & 0xFFFF;
        ghost = false;
        return this;
    }

    public void copyFrom(HuntState o) {
        x = o.x;
        y = o.y;
        heading = o.heading;
        ghost = o.ghost;
    }

    public int px() { return x >> 16; }
    public int py() { return y >> 16; }
}
