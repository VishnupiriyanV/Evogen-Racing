package party.common.game;

/** Every minigame the framework knows. code is what goes on the wire. */
public enum MinigameId {
    ROULETTE(1, "Buckshot Roulette", false),
    GOLD_RUSH(2, "Gold Rush", false),
    NEON_RACE(3, "Neon Race", true),
    KING_OF_THE_HILL(4, "King of the Hill", true),
    SHADOW_HUNT(5, "Shadow Hunt", true);

    public final int code;
    public final String displayName;
    public final boolean realtime;

    MinigameId(int code, String displayName, boolean realtime) {
        this.code = code;
        this.displayName = displayName;
        this.realtime = realtime;
    }

    public static MinigameId fromCode(int code) {
        for (MinigameId id : values()) {
            if (id.code == code) return id;
        }
        throw new IllegalArgumentException("unknown minigame code " + code);
    }
}
