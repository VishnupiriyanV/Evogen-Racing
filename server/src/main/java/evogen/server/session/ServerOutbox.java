package evogen.server.session;

import java.nio.ByteBuffer;

public interface ServerOutbox {
    void lobby(int connId, int type, byte[] body, int len);

    void closeLobby(int connId);

    void reliable(int playerId, int channel, int type, byte[] body, int len);

    int unreliable(int playerId, int type, ByteBuffer body, int tag);

    void dropUdp(int playerId);

    long rttMicros(int playerId);

    void setTransport(int playerId, int connId, boolean tcp);

    void tunnelIn(int playerId, byte[] packet);
}
