package party.server.games;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;

/**
 * King of the Hill (docs/games/40-king-of-the-hill.md). Skeleton: registered under its real id and plays like the stub
 * (5 s, random placements) until the game is built.
 */
public final class HillGame implements Minigame {
    private final StubGame stub = new StubGame(MinigameId.KING_OF_THE_HILL);

    @Override public MinigameId id() { return MinigameId.KING_OF_THE_HILL; }
    @Override public void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks) { stub.onStart(ctx, seats, countdownTicks); }
    @Override public void onMessage(int playerId, int type, ByteBuffer body) { }
    @Override public void tick(int tick) { stub.tick(tick); }
    @Override public void onConnectionChanged(int playerId, boolean connected) { }
    @Override public boolean isComplete() { return stub.isComplete(); }
    @Override public Map<Integer, Integer> placements() { return stub.placements(); }
    @Override public int maxDurationTicks() { return stub.maxDurationTicks(); }
}
