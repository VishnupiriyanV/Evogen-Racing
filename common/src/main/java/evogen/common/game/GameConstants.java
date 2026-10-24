package evogen.common.game;

public final class GameConstants {
    public static final int TICK_HZ = 30;
    public static final long TICK_NS = 33_333_333L;
    public static final int MAX_PLAYERS = 16;
    public static final int MIN_PLAYERS = 2;
    public static final int AVATAR_COUNT = 8;
    /** Spectators (E-GAME-11) get ids 100..107: never a seat, never a car. */
    public static final int SPECTATOR_ID_BASE = 100;
    public static final int MAX_SPECTATORS = 8;

    public static boolean isSpectatorId(int id) {
        return id >= SPECTATOR_ID_BASE && id < SPECTATOR_ID_BASE + MAX_SPECTATORS;
    }

    private GameConstants() {}
}
