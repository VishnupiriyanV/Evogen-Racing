package party.netclient.bot;

import java.nio.ByteBuffer;
import party.netclient.ClientModel;

/** Bot for King of the Hill (docs/games/40-king-of-the-hill.md). Skeleton: idles until the game is built. */
public final class HillBotBrain implements BotBrain {
    @Override public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {}
    @Override public void onMessage(int type, ByteBuffer body, BotActions out) {}
    @Override public void onTick(BotActions out) {}
}
