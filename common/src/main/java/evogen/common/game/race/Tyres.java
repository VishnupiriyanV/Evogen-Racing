package evogen.common.game.race;

/**
 * Tyre compounds and wear (the tyre rule, {@link Track#tyres}). Integer only.
 *
 * Wear is kept in {@link CarState#wear} as Q16.16 of 1/10000 of a tyre's life: every tick a car adds the distance it
 * covered divided by its compound's life. A tyre's life is a share of a full Grand Prix distance ({@link #GP_PX}, 305
 * km at real scale): soft 12 %, medium 20 %, hard 30 %. So a short race (10 % of a GP) runs on softs without a stop, a
 * medium race (25 %) needs one stop, a long race (50 %) one or two. Softer tyres grip more: soft +6 %, medium +3 %,
 * hard as before. Worn tyres grip less in proportion, down to {@link #WORN_PCT} % at the end of their life, and past it
 * they fall off a cliff to {@link #CLIFF_PCT} %. Grip and traction both use the factor.
 */
public final class Tyres {
    private Tyres() {}

    public static final int SOFT = 0, MEDIUM = 1, HARD = 2, COMPOUNDS = 3;
    public static final String[] NAMES = {"SOFT", "MEDIUM", "HARD"};

    /** A full Grand Prix distance (305 km) in px at real scale. */
    public static final long GP_PX = 305_000L * Tracks.PX_PER_M_X100 / 100;
    /** Each compound's life in px. */
    public static final long[] LIFE_PX = {GP_PX * 12 / 100, GP_PX * 20 / 100, GP_PX * 30 / 100};
    /** Grip of a new tyre, percent of the old (single) tyre. */
    public static final int[] NEW_PCT = {106, 103, 100};
    /** Grip left at the end of a tyre's life (percent of new) and past it. */
    public static final int WORN_PCT = 82, CLIFF_PCT = 60;
    /** Wear at the end of a tyre's life (Q16.16 of 1/10000). */
    public static final int LIFE = 10_000 << 16;
    /** Wear stops counting at two lives (the cliff is reached at one; an int would wrap past 3.3). */
    public static final int WEAR_CAP = 2 * LIFE;

    /** Wear added by covering {@code distanceQ16} (Q16.16 px) on {@code compound}. */
    public static int wearFor(int compound, int distanceQ16) {
        return (int) ((long) Math.abs(distanceQ16) * 10_000L / LIFE_PX[compound]);
    }

    /** Grip and traction multiplier (Q16.16) of {@code compound} at {@code wear}. */
    public static int factor(int compound, int wear) {
        long pct;
        if (wear >= LIFE) {
            pct = (long) NEW_PCT[compound] * CLIFF_PCT;
        } else {
            long used = (long) wear * 1000 / LIFE;                      // per mille of the life
            pct = (long) NEW_PCT[compound] * (100_000 - (100 - WORN_PCT) * used) / 1000;
        }
        return (int) ((pct << 16) / 10_000);
    }

    /**
     * Top-speed multiplier (Q16.16): 85 % fixed plus 15 % of the grip factor. Lost grip alone barely showed on a
     * fast circuit (a bot on Monza lost 1.5 s a lap past the cliff); this way the end of a set costs ~2 % of top
     * speed and the cliff ~5 %, about 1.5 and 3.5 s a lap on Monza.
     */
    public static int topFactor(int compound, int wear) {
        return (int) ((85L << 16) / 100 + (long) factor(compound, wear) * 15 / 100);
    }

    /** Percent of the life used (for the HUD), 0..100+. */
    public static int wornPct(int wear) {
        return (int) ((long) wear * 100 / LIFE);
    }

    /** The starting compound for a race of {@code distancePx}: the softest that lasts, else medium (stop planned). */
    public static int startFor(long distancePx) {
        if (distancePx <= LIFE_PX[SOFT] * 9 / 10) return SOFT;
        return MEDIUM;
    }

    /** The compound fitted at a stop with {@code remainingPx} to go: the softest that lasts it, else the hardest. */
    public static int nextFor(long remainingPx) {
        for (int c = SOFT; c < COMPOUNDS; c++) if (remainingPx <= LIFE_PX[c] * 9 / 10) return c;
        return HARD;
    }
}
