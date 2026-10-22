package evogen.netclient.bot;

import java.util.SplittableRandom;

public interface BotActions {
    void sendInput(byte[] body, int len);
    SplittableRandom random();
}
