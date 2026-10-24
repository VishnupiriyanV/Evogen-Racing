package evogen.common.game;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import evogen.common.net.ByteIO;

public final class LobbyCodec {
    /**
     * 2: PlayerInfo flags carry the team (E-GAME-9), SET_TEAM.
     * 3: HELLO flags byte gains bit1 spectator, LOBBY_STATE ends with the spectator count (E-GAME-11).
     */
    public static final int PROTO_VERSION = 3;
    public static final int HELLO_BOT = 1, HELLO_SPECTATOR = 1 << 1;

    public static final int PHASE_LOBBY = 0;
    public static final int PHASE_COUNTDOWN = 1;
    public static final int PHASE_IN_SESSION = 2;

    public static final int TRANSPORT_UDP = 0;
    public static final int TRANSPORT_TCP = 1;

    public static final String REJECT_FULL = "Game full";
    public static final String REJECT_IN_PROGRESS = "Game in progress";
    public static final String REJECT_BAD_VERSION = "Bad protocol version";
    public static final String REJECT_BAD_NAME = "Bad name";
    public static final String REJECT_SPECTATORS_FULL = "Spectators full";

    public record Hello(int protoVersion, long prevToken, String name, int avatarIdx, boolean bot, boolean spectator) {
        public Hello(int protoVersion, long prevToken, String name, int avatarIdx, boolean bot) {
            this(protoVersion, prevToken, name, avatarIdx, bot, false);
        }
    }

    public record Welcome(int playerId, long token, int udpPort, int tickHz, boolean inSession) {}

    public record LobbySeat(PlayerInfo player, boolean ready) {}

    public record LobbyState(int phase, int countdownTicks, List<LobbySeat> seats, int spectators) {
        public LobbyState(int phase, int countdownTicks, List<LobbySeat> seats) {
            this(phase, countdownTicks, seats, 0);
        }
    }

    private LobbyCodec() {}

    public static void encodeHello(ByteBuffer b, Hello m) {
        ByteIO.putU8(b, m.protoVersion());
        ByteIO.putU32(b, m.prevToken());
        ByteIO.putString(b, m.name(), PlayerInfo.MAX_NAME_BYTES);
        ByteIO.putU8(b, m.avatarIdx());
        ByteIO.putU8(b, (m.bot() ? HELLO_BOT : 0) | (m.spectator() ? HELLO_SPECTATOR : 0));
    }

    public static Hello decodeHello(ByteBuffer b) {
        int version = ByteIO.getU8(b);
        long prevToken = ByteIO.getU32(b);
        String name = ByteIO.getString(b);
        int avatarIdx = ByteIO.getU8(b);
        int flags = ByteIO.getU8(b);
        return new Hello(version, prevToken, name, avatarIdx, (flags & HELLO_BOT) != 0, (flags & HELLO_SPECTATOR) != 0);
    }

    public static void encodeWelcome(ByteBuffer b, Welcome m) {
        ByteIO.putU8(b, m.playerId());
        ByteIO.putU32(b, m.token());
        ByteIO.putU16(b, m.udpPort());
        ByteIO.putU8(b, m.tickHz());
        putBool(b, m.inSession());
    }

    public static Welcome decodeWelcome(ByteBuffer b) {
        return new Welcome(ByteIO.getU8(b), ByteIO.getU32(b), ByteIO.getU16(b), ByteIO.getU8(b), getBool(b));
    }

    public static void encodeLobbyState(ByteBuffer b, LobbyState m) {
        ByteIO.putU8(b, m.phase());
        ByteIO.putU16(b, m.countdownTicks());
        ByteIO.putU8(b, m.seats().size());
        for (LobbySeat seat : m.seats()) {
            seat.player().write(b);
            putBool(b, seat.ready());
        }
        ByteIO.putU8(b, m.spectators());
    }

    public static LobbyState decodeLobbyState(ByteBuffer b) {
        int phase = ByteIO.getU8(b);
        int countdownTicks = ByteIO.getU16(b);
        int count = ByteIO.getU8(b);
        List<LobbySeat> seats = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            seats.add(new LobbySeat(PlayerInfo.read(b), getBool(b)));
        }
        return new LobbyState(phase, countdownTicks, seats, ByteIO.getU8(b));
    }

    public static void encodeSetReady(ByteBuffer b, boolean ready) { putBool(b, ready); }
    public static boolean decodeSetReady(ByteBuffer b) { return getBool(b); }

    public static void encodeSetAvatar(ByteBuffer b, int avatarIdx) { ByteIO.putU8(b, avatarIdx); }
    public static int decodeSetAvatar(ByteBuffer b) { return ByteIO.getU8(b); }

    public static void encodeSetTeam(ByteBuffer b, int team) { ByteIO.putU8(b, team); }
    public static int decodeSetTeam(ByteBuffer b) { return ByteIO.getU8(b); }

    public static void encodeReject(ByteBuffer b, String reason) {
        ByteIO.putString(b, reason, ByteIO.MAX_STRING_BYTES);
    }
    public static String decodeReject(ByteBuffer b) { return ByteIO.getString(b); }

    public static void encodeSetTransport(ByteBuffer b, int mode) { ByteIO.putU8(b, mode); }
    public static int decodeSetTransport(ByteBuffer b) { return ByteIO.getU8(b); }

    private static void putBool(ByteBuffer b, boolean v) { ByteIO.putU8(b, v ? 1 : 0); }
    private static boolean getBool(ByteBuffer b) { return ByteIO.getU8(b) != 0; }
}
