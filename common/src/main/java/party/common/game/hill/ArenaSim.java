package party.common.game.hill;

/**
 * King of the Hill shared simulation (docs/games/40 §2). Skeleton: the constants are fixed here so
 * codec, server and client agree once the game is built; the game itself still runs as a stub.
 */
public final class ArenaSim {
    public static final int ARENA_X = 480, ARENA_Y = 260, ARENA_RADIUS = 230;
    public static final int ZONE_START_RADIUS = 120, ZONE_END_RADIUS = 50;
    public static final int DISC_RADIUS = 18;
    public static final int MAX_SPEED = 4 << 16;
    public static final int THRUST = 22938;            // 0.35 px/tick^2
    public static final int FRICTION = 7864;           // 0.12
    public static final int DASH_SPEED = 10 << 16;
    public static final int DASH_TICKS = 6;
    public static final int DASH_COOLDOWN_TICKS = 60;
    public static final int ROUND_TICKS = 1800;        // 60 s

    private ArenaSim() {}
}
