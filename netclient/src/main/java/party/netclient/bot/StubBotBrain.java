package party.netclient.bot;

import java.nio.ByteBuffer;
import party.netclient.ClientModel;

/** For games without a real bot yet: does nothing, the stub game decides by itself. */
public final class StubBotBrain implements BotBrain {
    @Override public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {}
    @Override public void onMessage(int type, ByteBuffer body, BotActions out) {}
    @Override public void onTick(BotActions out) {}
}
