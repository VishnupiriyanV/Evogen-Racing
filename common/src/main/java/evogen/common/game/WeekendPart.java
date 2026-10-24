package evogen.common.game;

public enum WeekendPart {
    QUALIFYING(1, "Qualifying"),
    RACE(2, "Race"),
    /** Short reverse-grid race between qualifying and the race (--sprint=on, E-GAME-10). */
    SPRINT(3, "Sprint");

    public final int code;
    public final String displayName;

    WeekendPart(int code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    public static WeekendPart fromCode(int code) {
        for (WeekendPart p : values()) {
            if (p.code == code) return p;
        }
        throw new IllegalArgumentException("unknown weekend part " + code);
    }
}
