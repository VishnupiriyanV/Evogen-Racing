package evogen.common.game;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import evogen.common.net.ByteIO;

public final class LobbyCodec {
    /**
     * 2: session key in WELCOME, cookie in JOIN_REQ, AUTH trailer.
     * 3: PlayerInfo flags carry the team, SET_TEAM; HELLO flags byte gains bit1 spectator,
     *    LOBBY_STATE ends with the spectator count.
     * 4: INPUT_CMD entries may carry analog levels (Buttons.ANALOG).
     */
    public static final int PROTO_VERSION = 4;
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

    /** sessionKey (16 bytes as two u64 halves) keys the HMAC trailer on every UDP packet. */
    public record Welcome(int playerId, long token, int udpPort, int tickHz, boolean inSession, long keyHi, long keyLo) {
        public Welcome(int playerId, long token, int udpPort, int tickHz, boolean inSession) {
            this(playerId, token, udpPort, tickHz, inSession, 0, 0);
        }
    }

    public record LobbySeat(PlayerInfo player, boolean ready) {}

    /**
     * {@code length}: the race length the host chose (LENGTH_*), appended after spectators; {@code damage}: the damage
     * rule, appended after it. A reader that finds no byte there reads LENGTH_TRACK / off.
     */
    public record LobbyState(int phase, int countdownTicks, List<LobbySeat> seats, int spectators, int length,
                             boolean damage) {
        public LobbyState(int phase, int countdownTicks, List<LobbySeat> seats) {
            this(phase, countdownTicks, seats, 0, LENGTH_TRACK, false);
        }

        public LobbyState(int phase, int countdownTicks, List<LobbySeat> seats, int spectators) {
            this(phase, countdownTicks, seats, spectators, LENGTH_TRACK, false);
        }
    }

    public static void encodeSetDamage(ByteBuffer b, boolean on) { putBool(b, on); }
    public static boolean decodeSetDamage(ByteBuffer b) { return getBool(b); }

    /** Race lengths for SET_LENGTH and LOBBY_STATE: the tracks' own laps, or a share of a Grand Prix with tyres. */
    public static final int LENGTH_TRACK = 0, LENGTH_SHORT = 1, LENGTH_MEDIUM = 2, LENGTH_LONG = 3, LENGTHS = 4;
    public static final String[] LENGTH_NAMES = {"", "short", "medium", "long"};

    public static void encodeSetLength(ByteBuffer b, int length) { ByteIO.putU8(b, length); }
    public static int decodeSetLength(ByteBuffer b) { return ByteIO.getU8(b); }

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
        ByteIO.putU8(b, m.spectators());
        ByteIO.putU8(b, m.length());
        putBool(b, m.damage());
    }

    public static LobbyState decodeLobbyState(ByteBuffer b) {
        int phase = ByteIO.getU8(b);
        int countdownTicks = ByteIO.getU16(b);
        int count = ByteIO.getU8(b);
        List<LobbySeat> seats = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            seats.add(new LobbySeat(PlayerInfo.read(b), getBool(b)));
        }
        int spectators = ByteIO.getU8(b);
        int length = b.hasRemaining() ? Math.min(LENGTHS - 1, ByteIO.getU8(b)) : LENGTH_TRACK;
        boolean damage = b.hasRemaining() && getBool(b);
        return new LobbyState(phase, countdownTicks, seats, spectators, length, damage);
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
