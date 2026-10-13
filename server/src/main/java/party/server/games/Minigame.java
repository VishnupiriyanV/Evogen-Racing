package party.server.games;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;

/** Server side of one minigame (docs/04 §2). Called only from the server loop thread. */
public interface Minigame {
    MinigameId id();

    /** seats: players in seat order (index = seat). Called once, at MINIGAME_START. */
    void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks);

    /** A TURN_ACTION, NONCE or INPUT_CMD for this game. The gameId byte is already consumed. */
    void onMessage(int playerId, int type, ByteBuffer body);

    /** 30 Hz. */
    void tick(int tick);

    /** Realtime games only: true while snapshots should be sent. */
    default boolean wantsSnapshots() { return false; }

    /** Write ONLY what this viewer may know: baselineTick i32 followed by the game body. */
    default void writeSnapshotFor(int viewerId, int serverTick, ByteBuffer out) {}

    /** The packet carrying the snapshot for 'tick' to 'viewerId' was acknowledged. */
    default void onSnapshotAcked(int viewerId, int tick) {}

    /** Connection lost / regained. On reconnect, send this player the full current state. */
    void onConnectionChanged(int playerId, boolean connected);

    boolean isComplete();

    /** playerId -> placement 1..N. Ties share a placement. Valid once complete or on force-end. */
    Map<Integer, Integer> placements();

    /** Session force-ends the game after this many ticks. */
    int maxDurationTicks();
}
