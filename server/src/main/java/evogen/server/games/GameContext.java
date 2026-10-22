package party.server.games;

import java.util.SplittableRandom;
import party.server.ServerConfig;

public interface GameContext {
    int tick();
    void sendTo(int playerId, int channel, int type, byte[] body, int len);
    void broadcast(int channel, int type, byte[] body, int len);
    boolean isConnected(int playerId);
    long rttMicros(int playerId);
    SplittableRandom random();
    ServerConfig config();
    void log(String message);
}
