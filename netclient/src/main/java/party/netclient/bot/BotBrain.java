package party.netclient.bot;

import java.nio.ByteBuffer;
import party.netclient.ClientModel;

/** The decision-making half of a bot for one minigame (docs/04 §4). */
public interface BotBrain {
    void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks);
    /** A message for this game; the gameId byte is already consumed. */
    void onMessage(int type, ByteBuffer body, BotActions out);
    /** 30 Hz. */
    void onTick(BotActions out);
}
