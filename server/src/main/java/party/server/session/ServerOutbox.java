package party.server.session;

import java.nio.ByteBuffer;

/** Everything Session sends goes through here, so Session never touches a socket. */
public interface ServerOutbox {
    /** A TCP lobby frame to one socket (by connection id, since a rejected socket has no seat). */
    void lobby(int connId, int type, byte[] body, int len);

    void closeLobby(int connId);

    /** Reliable UDP message; silently skipped if the player has no UDP connection. */
    void reliable(int playerId, int channel, int type, byte[] body, int len);

    /** Unreliable UDP message on the realtime channel; returns the packet seq or -1. */
    int unreliable(int playerId, int type, ByteBuffer body, int tag);

    /** Forget the player's UDP connection (left or kicked). */
    void dropUdp(int playerId);

    long rttMicros(int playerId);

    /** Switch a player's UDP traffic to TCP TUNNEL frames on lobby socket connId (or back). */
    void setTransport(int playerId, int connId, boolean tcp);

    /** A packet the player sent through the tunnel. */
    void tunnelIn(int playerId, byte[] packet);
}
