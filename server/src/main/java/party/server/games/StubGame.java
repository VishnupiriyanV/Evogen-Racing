package party.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;

/** Placeholder for games that aren't built yet: waits 5 s and hands out random placements. */
public final class StubGame implements Minigame {
    public static final int DURATION_TICKS = 150;

    private final MinigameId id;
    private GameContext ctx;
    private int startTick;
    private int lastTick;
    private final Map<Integer, Integer> placements = new TreeMap<>();

    public StubGame(MinigameId id) {
        this.id = id;
    }

    @Override public MinigameId id() { return id; }

    @Override
    public void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks) {
        this.ctx = ctx;
        startTick = ctx.tick();
        lastTick = startTick;
        List<Integer> order = new ArrayList<>();
        for (PlayerInfo p : seats) order.add(p.id());
        // Fisher-Yates with the seeded random so test runs repeat
        for (int i = order.size() - 1; i > 0; i--) Collections.swap(order, i, ctx.random().nextInt(i + 1));
        for (int i = 0; i < order.size(); i++) placements.put(order.get(i), i + 1);
    }

    @Override public void onMessage(int playerId, int type, ByteBuffer body) {}
    @Override public void tick(int tick) { lastTick = tick; }
    @Override public void onConnectionChanged(int playerId, boolean connected) {}
    @Override public boolean isComplete() { return ctx != null && lastTick - startTick >= DURATION_TICKS; }
    @Override public Map<Integer, Integer> placements() { return placements; }
    @Override public int maxDurationTicks() { return DURATION_TICKS * 2; }
}
