package evogen.server.net;

import evogen.common.game.LobbyCodec;

public sealed interface LobbyEvent {
    int connId();

    record Hello(int connId, LobbyCodec.Hello hello) implements LobbyEvent {}
    record SetReady(int connId, boolean ready) implements LobbyEvent {}
    record SetAvatar(int connId, int avatarIdx) implements LobbyEvent {}
    record SetTeam(int connId, int team) implements LobbyEvent {}
    record SetLength(int connId, int length) implements LobbyEvent {}
    record SetDamage(int connId, boolean on) implements LobbyEvent {}
    record SetTransport(int connId, int mode) implements LobbyEvent {}
    record Closed(int connId) implements LobbyEvent {}
    record Tunnel(int connId, byte[] packet) implements LobbyEvent {}
}
