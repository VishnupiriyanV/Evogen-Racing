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
    /** Front-wing damage in percent (the damage rule): nose-first hits; costs cornering grip; repaired at a stop. */
    public int frontWing;
    /**
     * The grid slot the car was reset to (its garage in qualifying, for the pit-lane autopilot); -1 until reset. Not
     * part of the state on the wire, the hash or copyFrom: it is fixed for the session and both sides set it.
     */
    public int slot = -1;
    /** The tyre rule ({@link Tyres}): compound, wear (Q16.16 of 1/10000 of its life), ticks left of a pit stop, flags. */
    public int compound, wear, pitStop, pitFlags;
    /** ERS (with the tyre rule): energy in the battery, 0..{@link Ers#BATTERY_MAX}; it starts full. */
    public int battery;
    /**
     * pitFlags: the driver asked to box; the stop is done (the car drives out); the box button was down last tick
     * (a held key counts once); bits 3-4 the compound the driver picked for the stop, 0 = the team's choice, else
     * compound + 1 ({@link #pitChoice}).
     */
    public static final int PIT_REQUESTED = 1, PIT_SERVED = 1 << 1, PIT_HELD = 1 << 2;
    public static final int PIT_CHOICE_SHIFT = 3, PIT_CHOICE_MASK = 3 << PIT_CHOICE_SHIFT;
    /** Choices the box button cycles through: the team's pick, then soft, medium, hard. */
    public static final int PIT_CHOICES = Tyres.COMPOUNDS + 1;

    /** The compound picked for the next stop, or -1 for the team's choice ({@link Tyres#nextFor}). */
    public static int pitChoice(int pitFlags) {
        return ((pitFlags & PIT_CHOICE_MASK) >> PIT_CHOICE_SHIFT) - 1;
    }

    /** True when any tyre-rule field is set (sent in the own-car extension, part of the hash). */
    public boolean tyreState() { return compound != 0 || wear != 0 || pitStop != 0 || pitFlags != 0 || battery != 0; }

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
        frontWing = 0;
        this.slot = slot;
        compound = t.tyres ? Tyres.startFor(t.raceDistancePx()) : 0;
        wear = 0;
        pitStop = 0;
        pitFlags = 0;
        battery = t.tyres ? Ers.BATTERY_MAX : 0;
    }

    public void copyFrom(CarState o) {
        x = o.x; y = o.y; heading = o.heading; speed = o.speed; lat = o.lat;
        lap = o.lap; nextCp = o.nextCp; finished = o.finished; drsOpen = o.drsOpen;
        damage = o.damage;
        frontWing = o.frontWing;
        compound = o.compound; wear = o.wear; pitStop = o.pitStop; pitFlags = o.pitFlags; battery = o.battery;
    }

    public long hash() {
        long h = 17;
        h = h * 31 + x; h = h * 31 + y; h = h * 31 + heading; h = h * 31 + speed;
        h = h * 31 + lat;
        h = h * 31 + lap; h = h * 31 + nextCp; h = h * 31 + (finished ? 1 : 0);
        if (damage != 0) h = h * 31 + damage;   // an undamaged car keeps the pinned hash
        if (frontWing != 0) h = h * 31 + frontWing + 1_000_003;
        if (tyreState()) {                       // so does a car without the tyre rule
            h = h * 31 + compound; h = h * 31 + wear; h = h * 31 + pitStop; h = h * 31 + pitFlags; h = h * 31 + battery;
        }
        return h;
    }

    public boolean sameAs(CarState o) {
        return x == o.x && y == o.y && heading == o.heading && speed == o.speed && lat == o.lat
            && lap == o.lap && nextCp == o.nextCp && finished == o.finished && drsOpen == o.drsOpen
            && damage == o.damage && frontWing == o.frontWing && compound == o.compound && wear == o.wear && pitStop == o.pitStop
            && pitFlags == o.pitFlags && battery == o.battery;
    }
}
