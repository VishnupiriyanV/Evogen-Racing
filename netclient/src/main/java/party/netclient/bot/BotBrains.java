package party.netclient.bot;

import party.common.game.MinigameId;

/** Registers every finished bot brain on a BotClient. Games without one use StubBotBrain. */
public final class BotBrains {
    private BotBrains() {}

    public static BotClient registerAll(BotClient bot) {
        bot.registerBrain(MinigameId.ROULETTE, RouletteBotBrain::new);
        bot.registerBrain(MinigameId.GOLD_RUSH, GoldRushBotBrain::new);
        bot.registerBrain(MinigameId.NEON_RACE, RaceBotBrain::new);
        return bot;
    }
}
