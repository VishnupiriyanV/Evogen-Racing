package party.common.game.hunt;

/** Shadow Hunt payloads (docs/games/50 §4). Skeleton: message codes and roles only. */
public final class HuntCodec {
    public static final int EV_TAGGED = 1;
    public static final int ROLE_HUNTER = 0, ROLE_HIDER = 1;

    private HuntCodec() {}
}
