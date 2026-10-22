package evogen.netclient;

import evogen.common.game.LobbyCodec;

public sealed interface NetEvent {
    record Welcome(LobbyCodec.Welcome welcome) implements NetEvent {}
    record LobbyState(LobbyCodec.LobbyState state) implements NetEvent {}
    record Rejected(String reason) implements NetEvent {}
    record Joined(int playerId, long serverTick, int tickHz) implements NetEvent {}
    record Message(int channel, int type, byte[] body) implements NetEvent {}
    record Disconnected(String reason) implements NetEvent {}
    record ConnectFailed(String reason) implements NetEvent {}
}
