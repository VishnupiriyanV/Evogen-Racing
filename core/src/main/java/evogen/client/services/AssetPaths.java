package evogen.client.services;

public final class AssetPaths {
    public static final String FONT_TITLE = "fonts/TitilliumWeb-Black.ttf";
    public static final String FONT_BODY = "fonts/TitilliumWeb-Bold.ttf";
    public static final String FONT_RACE = "fonts/Orbitron-Black.ttf";
    public static final String FONT_MONO = "fonts/JetBrainsMono-Regular.ttf";

    public static final String PARTICLE_SPARK = "particles/spark.png";
    public static final String PARTICLE_STAR = "particles/star.png";
    public static final String PARTICLE_CIRCLE = "particles/circle.png";
    public static final String PARTICLE_SMOKE = "particles/smoke.png";

    public static final String CROWN = "icons/crown.png";
    public static final String TEX_ASPHALT = "textures/track/asphalt.jpg";
    public static final String TEX_GRASS = "textures/track/grass.jpg";
    public static final String TEX_GRAVEL = "textures/track/gravel.jpg";
    public static final String TEX_CONCRETE = "textures/track/concrete.jpg";
    /** Roadside ad strip: six mock ads (Tamil and Hindi with English), 512 x 64 px each, drawn by tools/MakeAds.java. */
    public static final String TEX_ADS = "textures/race/ads.png";
    public static final String TEX_SKY_NIGHT = "textures/sky/night.jpg";
    public static final String MODEL_TYRE = "models/track/tyre.obj";
    /** The qualifying paddock's pit building (Kenney Racing Kit, CC0). */
    public static final String MODEL_PIT_GARAGE = "models/race/pitsGarage.obj", MODEL_PIT_OFFICE = "models/race/pitsOfficeRoof.obj";
    public static final String CAR_MODEL = "models/race/f2002/f2002.obj";
    public static final String CAR_LIVERY = "models/race/f2002/livery.png";
    public static final String CAR_FALLBACK = "models/race/raceCarWhite.obj";
    public static final String LOGO_SYMBOL = "brand/png/evogen-symbol-512.png";
    public static final String LOGO_STACKED = "brand/png/evogen-stacked-1200.png";
    public static final String MUSIC_MENU = "music/menu.ogg";
    public static final String MUSIC_LOBBY = "music/lobby.ogg";
    public static final String MUSIC_RACE = "music/race.ogg";

    private AssetPaths() {}

    public static String avatar(int idx) { return "avatars/avatar_" + idx + ".png"; }
    /** Optional white helmet art, tinted in the team colour; the procedural helmet is used when absent. */
    public static String helmet(int idx) { return "avatars/helmet_" + idx + ".png"; }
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
