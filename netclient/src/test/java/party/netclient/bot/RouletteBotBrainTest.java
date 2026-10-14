package party.netclient.bot;

import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRules;
import static org.junit.jupiter.api.Assertions.*;

class RouletteBotBrainTest {
    private final SplittableRandom rnd = new SplittableRandom(3);

    private static RouletteCodec.TurnPrompt prompt(int live, int blank, boolean saw, List<Integer> myItems, int oppHealth) {
        return new RouletteCodec.TurnPrompt(10, 0, 450, false, new RouletteCodec.Table(1, 0, live + blank, live, blank, saw, List.of(
                new RouletteCodec.SeatState(0, 3, false, myItems),
                new RouletteCodec.SeatState(1, oppHealth, false, List.of()),
                new RouletteCodec.SeatState(2, 0, false, List.of()))));
    }

    @Test void shootsSelfWhenBlankIsLikely() {
        RouletteCodec.TurnAction a = RouletteBotBrain.decide(prompt(1, 4, false, List.of(), 3), 0, null, rnd);
        assertEquals(RouletteCodec.ACTION_SHOOT, a.action());
        assertEquals(0, a.targetId());
        assertEquals(10, a.promptStep());
    }

    @Test void shootsTheLivingOpponentWhenLiveIsLikely() {
        RouletteCodec.TurnAction a = RouletteBotBrain.decide(prompt(4, 1, false, List.of(), 3), 0, null, rnd);
        assertEquals(1, a.targetId(), "never the dead seat");
    }

    @Test void peeksWhenUnsureAndSawsAKnownLive() {
        assertEquals(RouletteRules.ITEM_MAGNIFIER,
                RouletteBotBrain.decide(prompt(2, 2, false, List.of(RouletteRules.ITEM_MAGNIFIER, RouletteRules.ITEM_SAW), 3), 0, null, rnd).item());
        assertEquals(RouletteRules.ITEM_SAW,
                RouletteBotBrain.decide(prompt(2, 2, false, List.of(RouletteRules.ITEM_SAW), 3), 0, true, rnd).item());
        assertEquals(0, RouletteBotBrain.decide(prompt(2, 2, false, List.of(RouletteRules.ITEM_SAW), 3), 0, false, rnd).targetId(),
                "known blank: shoot yourself and keep the turn");
    }

    @Test void healsAndCuffs() {
        RouletteCodec.TurnPrompt p = prompt(3, 1, false, List.of(RouletteRules.ITEM_CIGARETTES, RouletteRules.ITEM_CUFFS), 3);
        assertEquals(RouletteRules.ITEM_CIGARETTES, RouletteBotBrain.decide(p, 0, null, rnd).item());
        RouletteCodec.TurnAction cuff = RouletteBotBrain.decide(prompt(3, 1, false, List.of(RouletteRules.ITEM_CUFFS), 3), 0, null, rnd);
        assertEquals(RouletteRules.ITEM_CUFFS, cuff.item());
        assertEquals(1, cuff.targetId());
    }
}
