package evogen.server.session;

import java.nio.ByteBuffer;
import evogen.common.net.Connection;

public interface ServerOutbox {
    void lobby(int connId, int type, byte[] body, int len);

    void closeLobby(int connId);

    void reliable(int playerId, int channel, int type, byte[] body, int len);

    int unreliable(int playerId, int type, ByteBuffer body, int tag);

    void dropUdp(int playerId);

    long rttMicros(int playerId);

    void setTransport(int playerId, int connId, boolean tcp);

    void tunnelIn(int playerId, byte[] packet);

    /** E-NET-7: false when this viewer's congestion budget is spent; the snapshot is skipped (never a reliable message). */
    default boolean allowSnapshot(int playerId, int bytes) { return true; }

    /** E-NET-7: bytes per tick this viewer's link can take, the budget for E-NET-2's priority snapshots. */
    default int snapshotBudget(int playerId) { return Connection.MAX_PAYLOAD; }
}
