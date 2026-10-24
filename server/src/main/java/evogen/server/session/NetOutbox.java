package evogen.server.session;

import java.nio.ByteBuffer;
import evogen.common.game.GameConstants;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;
import evogen.server.net.TcpLobbyServer;
import evogen.server.net.UdpServer;

public final class NetOutbox implements ServerOutbox {
    private final UdpServer udp;
    private TcpLobbyServer tcp;

    public NetOutbox(UdpServer udp) {
        this.udp = udp;
    }

    public void setTcp(TcpLobbyServer tcp) {
        this.tcp = tcp;
        udp.setTunnelSink((connId, data, len) -> tcp.send(connId, MsgType.TUNNEL, data, len));
    }

    @Override public void lobby(int connId, int type, byte[] body, int len) { tcp.send(connId, type, body, len); }
    @Override public void closeLobby(int connId) { tcp.close(connId); }

    @Override
    public void reliable(int playerId, int channel, int type, byte[] body, int len) {
        Connection c = udp.connection(playerId);
        if (c != null) c.sendReliable(channel, type, body, 0, len);
    }

    @Override
    public int unreliable(int playerId, int type, ByteBuffer body, int tag) {
        Connection c = udp.connection(playerId);
        return c == null ? -1 : c.sendUnreliable(type, body, tag, System.nanoTime());
    }

    @Override public void dropUdp(int playerId) { udp.drop(playerId); }

    @Override public void setTransport(int playerId, int connId, boolean tcp) { udp.setTransport(playerId, connId, tcp); }
    @Override public void tunnelIn(int playerId, byte[] packet) { udp.tunnelIn(playerId, packet, System.nanoTime()); }

    @Override
    public boolean allowSnapshot(int playerId, int bytes) {
        Connection c = udp.connection(playerId);
        return c == null || c.rate().allowSnapshot(bytes, System.nanoTime());
    }

    @Override
    public int snapshotBudget(int playerId) {
        Connection c = udp.connection(playerId);
        return c == null ? Connection.MAX_PAYLOAD : Math.min(Connection.MAX_PAYLOAD, c.rate().bytesPerTick(GameConstants.TICK_HZ));
    }

    @Override
    public long rttMicros(int playerId) {
        Connection c = udp.connection(playerId);
        return c == null ? 0 : c.rtt().srttUs();
    }
}
