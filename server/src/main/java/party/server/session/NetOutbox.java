package party.server.session;

import java.nio.ByteBuffer;
import party.common.net.Connection;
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

    @Override
    public long rttMicros(int playerId) {
        Connection c = udp.connection(playerId);
        return c == null ? 0 : c.rtt().srttUs();
    }
}
