package party.client.services;

import com.badlogic.gdx.graphics.Color;
import party.common.game.MinigameId;

/** The "Neon Party Night" colours (docs/05 §2). Never modify these instances; copy first. */
public final class Palette {
    public static final Color BG_DEEP = Color.valueOf("0E0B16");
    public static final Color BG = Color.valueOf("151023");
    public static final Color PANEL = Color.valueOf("1E1830");
    public static final Color PANEL_LIGHT = Color.valueOf("2A2240");
    public static final Color STROKE = Color.valueOf("3A3052");
    public static final Color TEXT = Color.valueOf("F2EEF7");
    public static final Color TEXT_MUTED = Color.valueOf("9B92A8");
    public static final Color CTA = Color.valueOf("FF7A59");
    public static final Color CTA_HOVER = Color.valueOf("FF946F");
    public static final Color SUCCESS = Color.valueOf("5BC98D");
    public static final Color GOLD = Color.valueOf("FFD34E");
    public static final Color WARN = GOLD;
    public static final Color DANGER = Color.valueOf("FF5A3C");
    public static final Color NEON_CYAN = Color.valueOf("3CF2FF");
    public static final Color VIOLET = Color.valueOf("7B5CFF");
    /** Network diagnostics only (ghosts, netgraph). Never gameplay. */
    public static final Color DIAGNOSTIC = Color.valueOf("FF6EA8");

    public static final Color SILVER = Color.valueOf("C9D1E0");
    public static final Color BRONZE = Color.valueOf("D08A4E");

    private static final Color[] PLAYERS = {
            Color.valueOf("E5A44A"), Color.valueOf("58B4E8"), Color.valueOf("5BC98D"), Color.valueOf("AE92F5")};

    private Palette() {}

    public static Color player(int colorIdx) {
        return PLAYERS[Math.floorMod(colorIdx, PLAYERS.length)];
    }

    public static Color accent(MinigameId id) {
        if (id == null) return CTA;
        return switch (id) {
            case ROULETTE -> CTA;
            case GOLD_RUSH -> GOLD;
            case NEON_RACE -> NEON_CYAN;
            case KING_OF_THE_HILL -> VIOLET;
            case SHADOW_HUNT -> Color.valueOf("4FD1C5");
        };
    }

    public static Color medal(int placement) {
        return switch (placement) {
            case 1 -> GOLD;
            case 2 -> SILVER;
            case 3 -> BRONZE;
            default -> STROKE;
        };
    }
}
