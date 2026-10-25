package evogen.common.game.race;

public final class CarState {
    public int x, y;
    public int heading;
    public int speed;
    /** Sideways velocity in Q16.16 px/tick, + = to the car's left. Non-zero only while the tyres slide. */
    public int lat;
    public int lap;
    /** Tyre wear 0 (new) .. {@link CarSim#WEAR_MAX} (E-GAME-4; stays 0 without tyres). */
    public int tyreWear;
    /** Ticks stood still in the pit box so far (new tyres at {@link CarSim#PIT_STOP_TICKS}). */
    public int pitTicks;
    public int nextCp;
    public boolean finished;
    public boolean drsOpen;

    public void reset(Track t, int slot) {
        x = t.startX[slot] << 16;
        y = t.startY[slot] << 16;
        heading = t.startHeading;
        speed = 0;
        lat = 0;
        tyreWear = 0;
        pitTicks = 0;
        lap = 0;
        nextCp = 1;
        finished = false;
        drsOpen = false;
    }

    public void copyFrom(CarState o) {
        x = o.x; y = o.y; heading = o.heading; speed = o.speed; lat = o.lat;
        tyreWear = o.tyreWear; pitTicks = o.pitTicks;
        lap = o.lap; nextCp = o.nextCp; finished = o.finished; drsOpen = o.drsOpen;
    }

    public long hash() {
        long h = 17;
        h = h * 31 + x; h = h * 31 + y; h = h * 31 + heading; h = h * 31 + speed;
        h = h * 31 + lat;
        h = h * 31 + lap; h = h * 31 + nextCp; h = h * 31 + (finished ? 1 : 0);
        // tyre fields only count when used, so the no-tyres hash (CarSimTest) is unchanged
        if (tyreWear != 0 || pitTicks != 0) { h = h * 31 + tyreWear; h = h * 31 + pitTicks; }
        return h;
    }

    public boolean sameAs(CarState o) {
        return x == o.x && y == o.y && heading == o.heading && speed == o.speed && lat == o.lat
            && tyreWear == o.tyreWear && pitTicks == o.pitTicks
            && lap == o.lap && nextCp == o.nextCp && finished == o.finished && drsOpen == o.drsOpen;
    }
}
