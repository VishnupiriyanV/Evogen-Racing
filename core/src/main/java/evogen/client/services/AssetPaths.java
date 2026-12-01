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

    public static final String TEX_ASPHALT = "textures/track/asphalt.jpg";
    public static final String TEX_GRASS = "textures/track/grass.jpg";
    public static final String TEX_GRAVEL = "textures/track/gravel.jpg";
    public static final String TEX_CONCRETE = "textures/track/concrete.jpg";
    public static final String MODEL_TYRE = "models/track/tyre.obj";
    /**
     * Circuit props. The grandstand, garage and pit office (tools/make_env.py, Blender) and the floodlight post and pines
     * (tools/make_props.py) are each built on a one-unit footprint that the placement code scales up.
     */
    public static final String MODEL_PIT_GARAGE = "models/race/garage.obj", MODEL_PIT_OFFICE = "models/race/garageOffice.obj";
    public static final String MODEL_GRANDSTAND = "models/race/grandstand.obj", MODEL_LAMP_POST = "models/race/floodlightPost.obj";
    /**
     * Circuit environment from tools/make_env.py, in world units at the cars' scale: the pit crew (groups crew_stop,
     * crew_idle), sponsor hoardings (groups board0..board7), pit wall with a team stand, marshal post, sponsor bridge
     * and podium. Textures env.png and sponsors.png sit next to them.
     */
    public static final String MODEL_TERRACE = "models/race/terrace.obj";
    public static final String MODEL_CREW = "models/race/crew.obj", MODEL_BOARDS = "models/race/boards.obj";
    public static final String MODEL_PIT_WALL = "models/race/pitwall.obj", MODEL_MARSHAL = "models/race/marshal.obj";
    public static final String MODEL_BRIDGE = "models/race/bridge.obj", MODEL_PODIUM = "models/race/podium.obj";
    public static final String MODEL_TREE = "models/race/pine.obj", MODEL_TREE_SMALL = "models/race/pineSmall.obj";
    public static final String CAR_MODEL = "models/race/evo26/evo26.obj";
    public static final String CAR_LIVERY = "models/race/evo26/livery.png";
    public static final String CAR_FALLBACK = "models/race/raceCarWhite.obj";
    public static final String LOGO_SYMBOL = "brand/png/evogen-symbol-512.png";
    public static final String LOGO_STACKED = "brand/png/evogen-stacked-1200.png";
    public static final String MUSIC_MENU = "music/menu.ogg";
    public static final String MUSIC_LOBBY = "music/lobby.ogg";
    public static final String MUSIC_RACE = "music/race.ogg";

    private AssetPaths() {}

    /** Optional white helmet art, tinted in the team colour; the procedural helmet is used when absent. */
    public static String helmet(int idx) { return "avatars/helmet_" + idx + ".png"; }
    public static String sfx(String name) { return "sfx/" + name + ".ogg"; }

    public static String[] allTextures() {
        java.util.List<String> all = new java.util.ArrayList<>();
        all.add(LOGO_SYMBOL);
        all.add(LOGO_STACKED);
        all.add(PARTICLE_SPARK);
        all.add(PARTICLE_STAR);
        all.add(PARTICLE_CIRCLE);
        all.add(PARTICLE_SMOKE);
        return all.toArray(new String[0]);
    }
}
