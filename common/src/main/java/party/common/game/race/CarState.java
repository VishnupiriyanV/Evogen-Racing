package party.common.game.race;

/** Complete simulation state of one car. Mutable, copied with copyFrom(). All ints. */
public final class CarState {
    public int x, y;        // Q16.16 world px (y-up)
    public int heading;     // binary angle 0..65535
    public int speed;       // Q16.16 px per tick (negative = reversing)
    public int lap;         // completed laps
    public int nextCp;      // index of the checkpoint the car must reach next
    public boolean finished;
    /** DRS flap open (higher top speed). Not part of hash(): the reference hash predates DRS. */
    public boolean drsOpen;

    public void reset(Track t, int slot) {
        x = t.startX[slot] << 16;
        y = t.startY[slot] << 16;
        heading = t.startHeading;
        speed = 0;
        lap = 0;
        nextCp = 1;         // start is behind the finish zone: the first pass of zone 0 must not count
        finished = false;
        drsOpen = false;
    }

    public void copyFrom(CarState o) {
        x = o.x; y = o.y; heading = o.heading; speed = o.speed;
        lap = o.lap; nextCp = o.nextCp; finished = o.finished; drsOpen = o.drsOpen;
    }

    /** Order-sensitive hash for determinism tests. */
    public long hash() {
        long h = 17;
        h = h * 31 + x; h = h * 31 + y; h = h * 31 + heading; h = h * 31 + speed;
        h = h * 31 + lap; h = h * 31 + nextCp; h = h * 31 + (finished ? 1 : 0);
        return h;
    }

    public boolean sameAs(CarState o) {
        return x == o.x && y == o.y && heading == o.heading && speed == o.speed
            && lap == o.lap && nextCp == o.nextCp && finished == o.finished && drsOpen == o.drsOpen;
    }
}
