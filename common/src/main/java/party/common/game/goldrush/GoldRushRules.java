package party.common.game.goldrush;

import java.util.SplittableRandom;

/** Gold Rush Lite rules shared by server, client and bots (docs/games/20 §1-2). */
public final class GoldRushRules {
    public static final int TILES = 9;
    public static final int[] TILE_VALUES = {5, 3, 3, 1, 1, 1, 0, 0, -2};
    public static final int PHASES = 3;
    public static final int PICK_TIMEOUT_TICKS = 300;
    public static final int AFTER_PHASE_TICKS = 75;
    public static final int SHOWDOWN_TICKS = 210;
    public static final int MAX_DURATION_TICKS = 2700;
    public static final int ALL_TILES_MASK = (1 << TILES) - 1;

    private GoldRushRules() {}

    /** Split a tile between its diggers; Java division truncates toward zero (-2 / 2 = -1). */
    public static int share(int value, int diggers) {
        return value / diggers;
    }

    public static String tileName(int value) {
        return switch (value) {
            case 5 -> "Mother Lode";
            case 3 -> "Gold Vein";
            case 1 -> "Nugget";
            case 0 -> "Dirt";
            case -2 -> "Cave-in";
            default -> "?";
        };
    }

    /** The nine values in a fresh random order (Fisher-Yates). */
    public static int[] shuffledValues(SplittableRandom random) {
        int[] v = TILE_VALUES.clone();
        for (int i = v.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            int t = v[i];
            v[i] = v[j];
            v[j] = t;
        }
        return v;
    }
}
