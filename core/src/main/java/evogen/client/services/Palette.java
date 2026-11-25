package evogen.client.services;

import com.badlogic.gdx.graphics.Color;

/**
 * "Carbon" look: near-black graphite surfaces, white type and one brand accent (the logo's cyan) for primary
 * actions. Team colours stay the only other saturated colours on screen, so the cars and drivers carry the
 * colour, as on a TV timing graphic.
 */
public final class Palette {
    public static final Color BG_DEEP = Color.valueOf("08090B");
    public static final Color BG = Color.valueOf("0F1114");
    public static final Color PANEL = Color.valueOf("16191E");
    public static final Color PANEL_LIGHT = Color.valueOf("232830");
    public static final Color STROKE = Color.valueOf("353C47");
    public static final Color TEXT = Color.valueOf("F2F4F7");
    public static final Color TEXT_MUTED = Color.valueOf("8A929E");
    /** Primary buttons and focus: the brand cyan, with dark text ({@link #ON_CTA}) on it. */
    public static final Color CTA = Color.valueOf("22D3E6");
    public static final Color CTA_HOVER = Color.valueOf("6BE6F2");
    public static final Color ON_CTA = Color.valueOf("061014");
    public static final Color SUCCESS = Color.valueOf("2BB673");
    public static final Color GOLD = Color.valueOf("FFC83D");
    public static final Color WARN = GOLD;
    public static final Color DANGER = Color.valueOf("FF5A3C");
    public static final Color NEON_CYAN = Color.valueOf("3CF2FF");
    public static final Color VIOLET = Color.valueOf("7B5CFF");
    /** Timing purple: the session's fastest lap and pole (broadcast style). */
    public static final Color LAP_PURPLE = Color.valueOf("A24BFF");
    public static final Color DIAGNOSTIC = Color.valueOf("FF6EA8");

    public static final Color SILVER = Color.valueOf("C9D1E0");
    public static final Color BRONZE = Color.valueOf("D08A4E");

    /** Team colours by seat. The first four are the colour-blind-safe originals; badge shape (seat % 4) also tells seats apart. */
    private static final Color[] PLAYERS = {
            Color.valueOf("E5A44A"), Color.valueOf("58B4E8"), Color.valueOf("5BC98D"), Color.valueOf("AE92F5"),
            Color.valueOf("E5534B"), Color.valueOf("2EC4B6"), Color.valueOf("F4D35E"), Color.valueOf("9BDE53"),
            Color.valueOf("5A6FF0"), Color.valueOf("FF9F1C"), Color.valueOf("C9A9A6"), Color.valueOf("7FDBFF"),
            Color.valueOf("D0D4DC"), Color.valueOf("A1887F"), Color.valueOf("FFFFFF"), Color.valueOf("3D9970")};

    private Palette() {}

    public static Color player(int colorIdx) {
        return PLAYERS[Math.floorMod(colorIdx, PLAYERS.length)];
    }

    private static final String[] TEAM_NAMES = {"AMBER", "SKY", "MINT", "LILAC"};

    /** Constructor colour: the four colour-blind-safe seat colours, one per team (E-GAME-9). */
    public static Color team(int team) {
        return PLAYERS[Math.floorMod(team, TEAM_NAMES.length)];
    }

    public static String teamName(int team) {
        return TEAM_NAMES[Math.floorMod(team, TEAM_NAMES.length)];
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
