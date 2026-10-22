package party.server.games;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;

public interface Minigame {
    MinigameId id();

    void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks);

    void onMessage(int playerId, int type, ByteBuffer body);

    void tick(int tick);

    default boolean wantsSnapshots() { return false; }

    default void writeSnapshotFor(int viewerId, int serverTick, ByteBuffer out) {}

    default void onSnapshotAcked(int viewerId, int tick) {}

    void onConnectionChanged(int playerId, boolean connected);

    boolean isComplete();

    Map<Integer, Integer> placements();

    int maxDurationTicks();
}
