package party.server.games;

import java.security.SecureRandom;
import java.util.SplittableRandom;
import party.server.ServerConfig;

/** What a running minigame may do. Implemented by Session; everything happens on the loop thread. */
public interface GameContext {
    int tick();
    /** Reliable channels 0..2. */
    void sendTo(int playerId, int channel, int type, byte[] body, int len);
    /** To every connected seat. */
    void broadcast(int channel, int type, byte[] body, int len);
    boolean isConnected(int playerId);
    boolean isBot(int playerId);
    long rttMicros(int playerId);
    SecureRandom secureRandom();
    SplittableRandom random();
    ServerConfig config();
    void log(String message);
}
