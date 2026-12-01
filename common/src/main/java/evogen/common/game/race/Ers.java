package evogen.common.game.race;

/**
 * ERS, the overtake battery (with the tyre rule, races with a set length). Braking harvests: every tick the battery
 * gains 1/16 of the speed the car lost ({@link #HARVEST_SHIFT}), so a big stop from top speed refills about a third.
 * Holding the overtake button (ACTION, which also opens DRS where it is allowed) spends {@link #DRAIN} a tick for
 * {@link #ACCEL_BOOST} more push and {@link #TOP_PCT} % more top speed: a full battery lasts 4 s. Integer only.
 */
public final class Ers {
    private Ers() {}

    public static final int DRAIN = 1000, BATTERY_MAX = 4 * 30 * DRAIN;
    public static final int HARVEST_SHIFT = 4;
    /** Extra push while deploying: twice the engine's push at top speed. */
    public static final int ACCEL_BOOST = CarSim.ACCEL_TOP * 2;
    public static final int TOP_PCT = 104;

    public static boolean deploying(CarState s, Track t, int buttons, boolean throttle) {
        return t.tyres && throttle && (buttons & Buttons.ACTION) != 0 && s.battery >= DRAIN && s.pitStop == 0;
    }

    /** After the speed changed by braking from {@code before}: harvest a share of what was lost. */
    public static void harvest(CarState s, int before) {
        int lost = before - s.speed;
        if (lost > 0) s.battery = Math.min(BATTERY_MAX, s.battery + (lost >> HARVEST_SHIFT));
    }

    public static int percent(int battery) { return battery * 100 / BATTERY_MAX; }
}
