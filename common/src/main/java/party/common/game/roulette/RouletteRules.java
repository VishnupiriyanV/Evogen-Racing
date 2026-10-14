package party.common.game.roulette;

/**
 * Buckshot Roulette rules shared by the server, the bots and the client (docs/games/10 §2).
 * Pure constants and tiny helpers; no state.
 */
public final class RouletteRules {
    private RouletteRules() {}

    public static final int START_HEALTH = 3;
    public static final int MAX_HEALTH = 4;
    public static final int MIN_SHELLS = 2;
    public static final int MAX_SHELLS = 8;
    public static final int MAX_ITEMS = 6;
    /** Items dealt to each living player at every load: 1 or 2. */
    public static final int MIN_DEALT = 1, MAX_DEALT = 2;
    public static final int SAW_DAMAGE = 2;

    public static final int ITEM_NONE = 0;
    public static final int ITEM_MAGNIFIER = 1;
    public static final int ITEM_CIGARETTES = 2;
    public static final int ITEM_BEER = 3;
    public static final int ITEM_SAW = 4;
    public static final int ITEM_CUFFS = 5;
    public static final int ITEM_KINDS = 5;

    public static boolean isItem(int item) {
        return item >= ITEM_MAGNIFIER && item <= ITEM_CUFFS;
    }

    public static String itemName(int item) {
        return switch (item) {
            case ITEM_MAGNIFIER -> "Magnifier";
            case ITEM_CIGARETTES -> "Cigarettes";
            case ITEM_BEER -> "Beer";
            case ITEM_SAW -> "Handsaw";
            case ITEM_CUFFS -> "Handcuffs";
            default -> "?";
        };
    }
}
