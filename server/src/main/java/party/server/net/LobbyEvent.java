package party.server.net;

import party.common.game.LobbyCodec;

/** Something a TCP lobby connection reported. connId identifies the socket, not the seat. */
public sealed interface LobbyEvent {
    int connId();

    record Hello(int connId, LobbyCodec.Hello hello) implements LobbyEvent {}
    record SetReady(int connId, boolean ready) implements LobbyEvent {}
    record SetAvatar(int connId, int avatarIdx) implements LobbyEvent {}
    record SetTransport(int connId, int mode) implements LobbyEvent {}
    record Closed(int connId) implements LobbyEvent {}
    /** A whole UDP packet that came through the TCP socket (TCP transport mode, F6). */
    record Tunnel(int connId, byte[] packet) implements LobbyEvent {}
}
