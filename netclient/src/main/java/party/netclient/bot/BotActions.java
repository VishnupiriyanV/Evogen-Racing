package party.netclient.bot;

import java.util.SplittableRandom;

/** What a brain may do. */
public interface BotActions {
    void sendReliable(int channel, int type, byte[] body, int len);
    void sendInput(byte[] body, int len);
    SplittableRandom random();
    long nowNanos();
}
