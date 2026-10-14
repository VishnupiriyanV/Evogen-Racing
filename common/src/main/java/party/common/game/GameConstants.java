package party.common.game;

/** Constants shared by the server, client and bots. */
public final class GameConstants {
    public static final int TICK_HZ = 30;
    public static final long TICK_NS = 33_333_333L;
    public static final int MAX_PLAYERS = 4;
    public static final int MIN_PLAYERS = 2;
    public static final int AVATAR_COUNT = 8;

    private GameConstants() {}
}
