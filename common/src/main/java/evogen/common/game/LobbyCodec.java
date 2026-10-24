package evogen.common.game;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import evogen.common.net.ByteIO;

public final class LobbyCodec {
    public static final int PROTO_VERSION = 2;   // 2: E-NET-8 session key in WELCOME, cookie in JOIN_REQ, AUTH trailer

    public static final int PHASE_LOBBY = 0;
    public static final int PHASE_COUNTDOWN = 1;
    public static final int PHASE_IN_SESSION = 2;

    public static final int TRANSPORT_UDP = 0;
    public static final int TRANSPORT_TCP = 1;

    public static final String REJECT_FULL = "Game full";
    public static final String REJECT_IN_PROGRESS = "Game in progress";
    public static final String REJECT_BAD_VERSION = "Bad protocol version";
    public static final String REJECT_BAD_NAME = "Bad name";

    public record Hello(int protoVersion, long prevToken, String name, int avatarIdx, boolean bot) {}

    /** sessionKey (16 bytes as two u64 halves) keys the HMAC trailer on every UDP packet (E-NET-8). */
    public record Welcome(int playerId, long token, int udpPort, int tickHz, boolean inSession, long keyHi, long keyLo) {
        public Welcome(int playerId, long token, int udpPort, int tickHz, boolean inSession) {
            this(playerId, token, udpPort, tickHz, inSession, 0, 0);
        }
    }

    public record LobbySeat(PlayerInfo player, boolean ready) {}

    public record LobbyState(int phase, int countdownTicks, List<LobbySeat> seats) {}

    private LobbyCodec() {}

    public static void encodeHello(ByteBuffer b, Hello m) {
        ByteIO.putU8(b, m.protoVersion());
        ByteIO.putU32(b, m.prevToken());
        ByteIO.putString(b, m.name(), PlayerInfo.MAX_NAME_BYTES);
        ByteIO.putU8(b, m.avatarIdx());
        putBool(b, m.bot());
    }

    public static Hello decodeHello(ByteBuffer b) {
        return new Hello(ByteIO.getU8(b), ByteIO.getU32(b), ByteIO.getString(b), ByteIO.getU8(b), getBool(b));
    }

    public static void encodeWelcome(ByteBuffer b, Welcome m) {
        ByteIO.putU8(b, m.playerId());
        ByteIO.putU32(b, m.token());
        ByteIO.putU16(b, m.udpPort());
        ByteIO.putU8(b, m.tickHz());
        putBool(b, m.inSession());
        b.putLong(m.keyHi());
        b.putLong(m.keyLo());
    }

    public static Welcome decodeWelcome(ByteBuffer b) {
        return new Welcome(ByteIO.getU8(b), ByteIO.getU32(b), ByteIO.getU16(b), ByteIO.getU8(b), getBool(b),
                b.getLong(), b.getLong());
    }

    public static void encodeLobbyState(ByteBuffer b, LobbyState m) {
        ByteIO.putU8(b, m.phase());
        ByteIO.putU16(b, m.countdownTicks());
        ByteIO.putU8(b, m.seats().size());
        for (LobbySeat seat : m.seats()) {
            seat.player().write(b);
            putBool(b, seat.ready());
        }
    }

    public static LobbyState decodeLobbyState(ByteBuffer b) {
        int phase = ByteIO.getU8(b);
        int countdownTicks = ByteIO.getU16(b);
        int count = ByteIO.getU8(b);
        List<LobbySeat> seats = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            seats.add(new LobbySeat(PlayerInfo.read(b), getBool(b)));
        }
        return new LobbyState(phase, countdownTicks, seats);
    }

    public static void encodeSetReady(ByteBuffer b, boolean ready) { putBool(b, ready); }
    public static boolean decodeSetReady(ByteBuffer b) { return getBool(b); }

    public static void encodeSetAvatar(ByteBuffer b, int avatarIdx) { ByteIO.putU8(b, avatarIdx); }
    public static int decodeSetAvatar(ByteBuffer b) { return ByteIO.getU8(b); }

    public static void encodeReject(ByteBuffer b, String reason) {
        ByteIO.putString(b, reason, ByteIO.MAX_STRING_BYTES);
    }
    public static String decodeReject(ByteBuffer b) { return ByteIO.getString(b); }

    public static void encodeSetTransport(ByteBuffer b, int mode) { ByteIO.putU8(b, mode); }
    public static int decodeSetTransport(ByteBuffer b) { return ByteIO.getU8(b); }

    private static void putBool(ByteBuffer b, boolean v) { ByteIO.putU8(b, v ? 1 : 0); }
    private static boolean getBool(ByteBuffer b) { return ByteIO.getU8(b) != 0; }
}
