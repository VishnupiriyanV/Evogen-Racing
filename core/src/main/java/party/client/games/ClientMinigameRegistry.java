package party.client.games;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import party.client.services.AssetPaths;
import party.client.services.Palette;
import party.common.game.MinigameId;

/** Which view plays each game, and its intro card. Unfinished games use StubView. */
public final class ClientMinigameRegistry {
    private final Map<MinigameId, Function<GameRenderContext, ClientMinigame>> views = new EnumMap<>(MinigameId.class);
    private final Map<MinigameId, IntroCard> cards = new EnumMap<>(MinigameId.class);

    public ClientMinigameRegistry() {
        card(MinigameId.ROULETTE, "Live or blank? Only the shotgun knows.",
                new String[] {"Red shells are live, blue are blank. The order is secret.",
                        "Use items, then shoot yourself or a rival. A blank at yourself: go again.",
                        "Last one with charges wins. Every load is provably fair."},
                new String[][] {{"1-4 / S", "target"}, {"SPACE", "fire"}, {"Q W E R T", "items"}});
        card(MinigameId.GOLD_RUSH, "Dig where nobody else looks.",
                new String[] {"Nine hidden claims. Three digs.", "Only you see what you dig up.",
                        "Most gold after the showdown wins."},
                new String[][] {{"Click", "dig"}, {"1-9", "dig"}});
        card(MinigameId.NEON_RACE, "Monza, Monaco, Silverstone... in neon.",
                new String[] {"Hit every checkpoint. Brake before the corners.", "Close behind in a DRS zone? SPACE opens the flap.",
                        "Leave the track and you crawl."},
                new String[][] {{"W", "throttle"}, {"S", "brake"}, {"A D", "steer"}, {"SPACE", "DRS"}, {"C", "camera"}});
        card(MinigameId.KING_OF_THE_HILL, "Stand your ground.",
                new String[] {"Alone in the gold zone: +1 point a tick. It shrinks.", "Dash into rivals to shove them off.",
                        "Fall off: back in 1 s, minus 3. Most points in 60 s wins."},
                new String[][] {{"W A S D", "move"}, {"SPACE", "dash"}});
        card(MinigameId.SHADOW_HUNT, "Stay out of the light.",
                new String[] {"One hunter, three hiders.", "The hunter only sees what is in their light.",
                        "Survive 90 s, or tag them all."},
                new String[][] {{"W A S D", "move"}, {"SPACE", "scan"}});
    }

    private void card(MinigameId id, String teaser, String[] lines, String[][] controls) {
        cards.put(id, new IntroCard(id.displayName, teaser, lines, controls, Palette.accent(id), AssetPaths.gameIcon(id.code)));
    }

    public void register(MinigameId id, Function<GameRenderContext, ClientMinigame> factory) {
        views.put(id, factory);
    }

    public ClientMinigame create(MinigameId id, GameRenderContext ctx) {
        Function<GameRenderContext, ClientMinigame> f = views.get(id);
        return f != null ? f.apply(ctx) : new StubView(id, ctx, card(id));
    }

    public IntroCard card(MinigameId id) {
        return cards.get(id);
    }
}
