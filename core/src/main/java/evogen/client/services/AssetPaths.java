package party.client.services;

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
    public static final String LOGO_SYMBOL = "brand/png/miniparty-symbol-512.png";
    public static final String LOGO_STACKED = "brand/png/miniparty-stacked-1200.png";
    public static final String MUSIC_MENU = "music/menu.ogg";
    public static final String MUSIC_LOBBY = "music/lobby.ogg";
    public static final String MUSIC_RACE = "music/race.ogg";

    private AssetPaths() {}

    public static String avatar(int idx) { return "avatars/avatar_" + idx + ".png"; }
    public static String sfx(String name) { return "sfx/" + name + ".ogg"; }

    public static String[] allTextures() {
        java.util.List<String> all = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) all.add(avatar(i));
        all.add(CROWN);
        all.add(LOGO_SYMBOL);
        all.add(LOGO_STACKED);
        all.add(PARTICLE_SPARK);
        all.add(PARTICLE_STAR);
        all.add(PARTICLE_CIRCLE);
        all.add(PARTICLE_SMOKE);
        return all.toArray(new String[0]);
    }
}
