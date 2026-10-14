package party.netclient.bot;

/** Registers every finished bot brain on a BotClient. Games without one use StubBotBrain. */
public final class BotBrains {
    private BotBrains() {}

    public static BotClient registerAll(BotClient bot) {
        return bot;
    }
}
