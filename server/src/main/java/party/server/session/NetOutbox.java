package party.server.session;

import java.nio.ByteBuffer;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.server.net.TcpLobbyServer;
import party.server.net.UdpServer;

/** The real ServerOutbox: TCP frames go to the lobby server, UDP to the seat's Connection. */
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
    public long rttMicros(int playerId) {
        Connection c = udp.connection(playerId);
        return c == null ? 0 : c.rtt().srttUs();
    }
}
