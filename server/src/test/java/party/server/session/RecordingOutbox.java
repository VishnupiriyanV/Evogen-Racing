package party.server.session;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Remembers everything Session sends, for assertions. */
final class RecordingOutbox implements ServerOutbox {
    record Sent(String kind, int target, int channel, int type, byte[] body) {
        ByteBuffer buf() { return ByteBuffer.wrap(body); }
    }

    final List<Sent> sent = new ArrayList<>();
    final List<Integer> closed = new ArrayList<>();
    final List<Integer> dropped = new ArrayList<>();

    @Override
    public void lobby(int connId, int type, byte[] body, int len) {
        sent.add(new Sent("tcp", connId, -1, type, copy(body, len)));
    }

    @Override public void closeLobby(int connId) { closed.add(connId); }

    @Override
    public void reliable(int playerId, int channel, int type, byte[] body, int len) {
        sent.add(new Sent("udp", playerId, channel, type, copy(body, len)));
    }

    @Override
    public int unreliable(int playerId, int type, ByteBuffer body, int tag) {
        byte[] b = new byte[body.remaining()];
        body.get(b);
        sent.add(new Sent("udp", playerId, 3, type, b));
        return 0;
    }

    @Override public void dropUdp(int playerId) { dropped.add(playerId); }
    @Override public long rttMicros(int playerId) { return 0; }
    @Override public void setTransport(int playerId, int connId, boolean tcp) { sent.add(new Sent(tcp ? "tcp-mode" : "udp-mode", playerId, connId, -1, new byte[0])); }
    @Override public void tunnelIn(int playerId, byte[] packet) { sent.add(new Sent("tunnel-in", playerId, -1, -1, packet)); }

    List<Sent> ofType(int type) {
        return sent.stream().filter(s -> s.type() == type).toList();
    }

    List<Sent> ofType(int type, int target) {
        return sent.stream().filter(s -> s.type() == type && s.target() == target).toList();
    }

    Sent last(int type) {
        List<Sent> l = ofType(type);
        return l.isEmpty() ? null : l.get(l.size() - 1);
    }

    private static byte[] copy(byte[] b, int len) {
        byte[] c = new byte[len];
        System.arraycopy(b, 0, c, 0, len);
        return c;
    }
}
