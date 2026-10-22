package party.netclient.bot;

import java.nio.ByteBuffer;
import party.netclient.ClientModel;

public interface BotBrain {
    void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks);
    void onMessage(int type, ByteBuffer body, BotActions out);
    void onTick(BotActions out);
}
