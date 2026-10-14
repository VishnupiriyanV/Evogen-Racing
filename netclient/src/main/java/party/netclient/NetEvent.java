package party.netclient;

import party.common.game.LobbyCodec;

/** Everything the network threads hand to the render (or bot) thread. */
public sealed interface NetEvent {
    record Welcome(LobbyCodec.Welcome welcome) implements NetEvent {}
    record LobbyState(LobbyCodec.LobbyState state) implements NetEvent {}
    record Rejected(String reason) implements NetEvent {}
    record Joined(int playerId, long serverTick, int tickHz) implements NetEvent {}
    /** A UDP message after JOIN; body is a private copy starting at the message body. */
    record Message(int channel, int type, byte[] body) implements NetEvent {}
    record Disconnected(String reason) implements NetEvent {}
    record ConnectFailed(String reason) implements NetEvent {}
}
