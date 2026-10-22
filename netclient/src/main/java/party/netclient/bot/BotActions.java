package party.netclient.bot;

import java.util.SplittableRandom;

public interface BotActions {
    void sendReliable(int channel, int type, byte[] body, int len);
    void sendInput(byte[] body, int len);
    SplittableRandom random();
    long nowNanos();
}
