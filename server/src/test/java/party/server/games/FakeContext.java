package party.server.games;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import party.server.ServerConfig;

/** A GameContext that records what the game sends. */
final class FakeContext implements GameContext {
    record Sent(int to, int channel, int type, byte[] body) {
        /** Body after the gameId byte. */
        ByteBuffer payload() {
            ByteBuffer b = ByteBuffer.wrap(body);
            b.get();
            return b;
        }
    }

    static final int BROADCAST = -1;

    int tick;
    final List<Sent> sent = new ArrayList<>();
    final Set<Integer> disconnected = new HashSet<>();
    final List<String> log = new ArrayList<>();
    final ServerConfig config;
    final SecureRandom secure = new SecureRandom();
    final SplittableRandom random = new SplittableRandom(1);

    FakeContext(String... args) {
        config = ServerConfig.parse(args);
    }

    @Override public int tick() { return tick; }

    @Override
    public void sendTo(int playerId, int channel, int type, byte[] body, int len) {
        sent.add(new Sent(playerId, channel, type, java.util.Arrays.copyOf(body, len)));
    }

    @Override
    public void broadcast(int channel, int type, byte[] body, int len) {
        sent.add(new Sent(BROADCAST, channel, type, java.util.Arrays.copyOf(body, len)));
    }

    @Override public boolean isConnected(int playerId) { return !disconnected.contains(playerId); }
    @Override public boolean isBot(int playerId) { return false; }
    @Override public long rttMicros(int playerId) { return 0; }
    @Override public SecureRandom secureRandom() { return secure; }
    @Override public SplittableRandom random() { return random; }
    @Override public ServerConfig config() { return config; }
    @Override public void log(String message) { log.add(message); }

    List<Sent> ofType(int type) {
        return sent.stream().filter(s -> s.type() == type).toList();
    }

    Sent last(int type) {
        List<Sent> l = ofType(type);
        return l.isEmpty() ? null : l.get(l.size() - 1);
    }
}
