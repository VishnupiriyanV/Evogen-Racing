package party.common.game.hunt;

public final class HuntState {
    public int x, y;
    public int heading;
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
