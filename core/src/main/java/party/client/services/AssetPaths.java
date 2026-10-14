package party.client.services;

/** Every asset path in one place, so a rename touches one file (docs/06). */
public final class AssetPaths {
    public static final String FONT_TITLE = "fonts/LilitaOne-Regular.ttf";
    public static final String FONT_BODY = "fonts/Nunito-ExtraBold.ttf";
    public static final String FONT_RACE = "fonts/Orbitron-Black.ttf";
    public static final String FONT_MONO = "fonts/JetBrainsMono-Regular.ttf";

    public static final String PARTICLE_SPARK = "particles/spark.png";
    public static final String PARTICLE_STAR = "particles/star.png";
    public static final String PARTICLE_CIRCLE = "particles/circle.png";
    public static final String PARTICLE_SMOKE = "particles/smoke.png";

    public static final String CROWN = "icons/crown.png";
    /** The brand mark and the stacked logo (assets/brand/LOGO.md); drawn much smaller than their size. */
    public static final String LOGO_SYMBOL = "brand/png/miniparty-symbol-512.png";
    public static final String LOGO_STACKED = "brand/png/miniparty-stacked-1200.png";
    /** Looping tracks (assets/CREDITS.md): chiptunes by Juhani Junkala, the roulette drone by congusbongus. */
    public static final String MUSIC_MENU = "music/menu.ogg";
    public static final String MUSIC_LOBBY = "music/lobby.ogg";
    public static final String MUSIC_RACE = "music/race.ogg";
    public static final String MUSIC_HILL = "music/hill.ogg";
    public static final String MUSIC_HUNT = "music/hunt.ogg";
    public static final String MUSIC_ROULETTE = "music/roulette.ogg";

    public static final String[] GOLDRUSH = {
            "goldrush/dirt.png", "goldrush/hole.png", "goldrush/gold_big.png", "goldrush/gold_bar.png",
            "goldrush/nugget.png", "goldrush/pebbles.png", "goldrush/tnt.png", "goldrush/pickaxe.png"};

    private AssetPaths() {}

    public static String avatar(int idx) { return "avatars/avatar_" + idx + ".png"; }
    public static String gameIcon(int code) { return "icons/game_" + code + ".png"; }
    public static String sfx(String name) { return "sfx/" + name + ".ogg"; }

    /** Every texture the game may use, for the splash screen to preload. */
    public static String[] allTextures() {
        java.util.List<String> all = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) all.add(avatar(i));
        for (int i = 1; i <= 5; i++) all.add(gameIcon(i));
        all.add(CROWN);
        all.add(LOGO_SYMBOL);
        all.add(LOGO_STACKED);
        all.add(PARTICLE_SPARK);
        all.add(PARTICLE_STAR);
        all.add(PARTICLE_CIRCLE);
        all.add(PARTICLE_SMOKE);
        all.add("roulette/felt.png");
        java.util.Collections.addAll(all, GOLDRUSH);
        return all.toArray(new String[0]);
    }
}
