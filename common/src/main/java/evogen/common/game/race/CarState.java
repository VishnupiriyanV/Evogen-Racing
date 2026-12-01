package evogen.common.game.race;

public final class CarState {
    public int x, y;
    public int heading;
    public int speed;
    /** Sideways velocity in Q16.16 px/tick, + = to the car's left. Non-zero only while the tyres slide. */
    public int lat;
    public int lap;
    public int nextCp;
    public boolean finished;
    public boolean drsOpen;
    /** Damage in percent, 0..{@link CarSim#DAMAGE_MAX}; stays 0 unless the track has the damage rule. */
    public int damage;
    /**
     * The grid slot the car was reset to (its garage in qualifying, for the pit-lane autopilot); -1 until reset. Not
     * part of the state on the wire, the hash or copyFrom: it is fixed for the session and both sides set it.
     */
    public int slot = -1;

    public void reset(Track t, int slot) {
        x = t.startX[slot] << 16;
        y = t.startY[slot] << 16;
        heading = t.startHeadingOf(slot);
        speed = 0;
        lat = 0;
        lap = 0;
        nextCp = 1;
        finished = false;
        drsOpen = false;
        damage = 0;
        this.slot = slot;
    }

    public void copyFrom(CarState o) {
        x = o.x; y = o.y; heading = o.heading; speed = o.speed; lat = o.lat;
        lap = o.lap; nextCp = o.nextCp; finished = o.finished; drsOpen = o.drsOpen;
        damage = o.damage;
    }

    public long hash() {
        long h = 17;
        h = h * 31 + x; h = h * 31 + y; h = h * 31 + heading; h = h * 31 + speed;
        h = h * 31 + lat;
        h = h * 31 + lap; h = h * 31 + nextCp; h = h * 31 + (finished ? 1 : 0);
        if (damage != 0) h = h * 31 + damage;   // an undamaged car keeps the pinned hash
        return h;
    }

    public boolean sameAs(CarState o) {
        return x == o.x && y == o.y && heading == o.heading && speed == o.speed && lat == o.lat
            && lap == o.lap && nextCp == o.nextCp && finished == o.finished && drsOpen == o.drsOpen
            && damage == o.damage;
    }
}
