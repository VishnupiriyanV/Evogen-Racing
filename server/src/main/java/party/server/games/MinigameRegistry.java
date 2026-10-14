package party.server.games;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Supplier;
import party.common.game.MinigameId;

/** Which server class plays each minigame. Unbuilt games fall back to StubGame. */
public final class MinigameRegistry {
    private final Map<MinigameId, Supplier<Minigame>> factories = new EnumMap<>(MinigameId.class);

    public static MinigameRegistry standard() {
        MinigameRegistry r = new MinigameRegistry();
        for (MinigameId id : MinigameId.values()) r.register(id, () -> new StubGame(id));
        r.register(MinigameId.ROULETTE, RouletteGame::new);
        r.register(MinigameId.GOLD_RUSH, GoldRushGame::new);
        r.register(MinigameId.NEON_RACE, NeonRaceGame::new);
        r.register(MinigameId.KING_OF_THE_HILL, HillGame::new);
        r.register(MinigameId.SHADOW_HUNT, HuntGame::new);
        return r;
    }

    public void register(MinigameId id, Supplier<Minigame> factory) {
        factories.put(id, factory);
    }

    public Minigame create(MinigameId id) {
        Supplier<Minigame> f = factories.get(id);
        return f != null ? f.get() : new StubGame(id);
    }
}
