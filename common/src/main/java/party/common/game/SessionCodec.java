package party.common.game;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import party.common.net.ByteIO;

/**
 * Bodies of the UDP control and session messages (docs/03 §5.1). Encoders write into the
 * caller's buffer at its position; decoders read from a buffer positioned at the body.
 */
public final class SessionCodec {
    public static final int REASON_QUIT = 0;
    public static final int REASON_TIMEOUT = 1;
    public static final int REASON_KICKED = 2;
    public static final int REASON_SHUTDOWN = 3;

    public record JoinReq(long token, int playerId) {}

    public record JoinAck(int playerId, long serverTick, int tickHz) {}

    public record SessionStart(int rounds, List<Integer> gameIds, List<PlayerInfo> players) {}

    public record BoardEntry(int id, int score, int lastDelta) {}

    public record BoardState(int round, int rounds, int nextGameId, int durationTicks, List<BoardEntry> entries) {}

    public record MinigameIntro(int gameId, int durationTicks) {}

    public record MinigameStart(int gameId, int countdownTicks, List<Integer> seatPlayerIds) {}

    public record EndEntry(int id, int placement, int points, int total) {}

    public record MinigameEnd(int gameId, int durationTicks, List<EndEntry> entries) {}

    public record FinalEntry(int id, int total, int finalPlace) {}

    public record SessionEnd(int durationTicks, List<FinalEntry> entries) {}

    public record PlayerStatus(int id, boolean connected) {}

    private SessionCodec() {}

    public static void encodeJoinReq(ByteBuffer b, JoinReq m) {
        ByteIO.putU32(b, m.token());
        ByteIO.putU8(b, m.playerId());
    }

    public static JoinReq decodeJoinReq(ByteBuffer b) {
        return new JoinReq(ByteIO.getU32(b), ByteIO.getU8(b));
    }

    public static void encodeJoinAck(ByteBuffer b, JoinAck m) {
        ByteIO.putU8(b, m.playerId());
        ByteIO.putU32(b, m.serverTick());
        ByteIO.putU8(b, m.tickHz());
    }

    public static JoinAck decodeJoinAck(ByteBuffer b) {
        return new JoinAck(ByteIO.getU8(b), ByteIO.getU32(b), ByteIO.getU8(b));
    }

    public static void encodeDisconnect(ByteBuffer b, int reason) { ByteIO.putU8(b, reason); }
    public static int decodeDisconnect(ByteBuffer b) { return ByteIO.getU8(b); }

    public static void encodeSessionStart(ByteBuffer b, SessionStart m) {
        ByteIO.putU8(b, m.rounds());
        putU8List(b, m.gameIds());
        ByteIO.putU8(b, m.players().size());
        for (PlayerInfo p : m.players()) p.write(b);
    }

    public static SessionStart decodeSessionStart(ByteBuffer b) {
        int rounds = ByteIO.getU8(b);
        List<Integer> gameIds = getU8List(b);
        int count = ByteIO.getU8(b);
        List<PlayerInfo> players = new ArrayList<>(count);
        for (int i = 0; i < count; i++) players.add(PlayerInfo.read(b));
        return new SessionStart(rounds, gameIds, players);
    }

    public static void encodeBoardState(ByteBuffer b, BoardState m) {
        ByteIO.putU8(b, m.round());
        ByteIO.putU8(b, m.rounds());
        ByteIO.putU8(b, m.nextGameId());
        ByteIO.putU16(b, m.durationTicks());
        ByteIO.putU8(b, m.entries().size());
        for (BoardEntry e : m.entries()) {
            ByteIO.putU8(b, e.id());
            ByteIO.putI16(b, e.score());
            ByteIO.putI16(b, e.lastDelta());
        }
    }

    public static BoardState decodeBoardState(ByteBuffer b) {
        int round = ByteIO.getU8(b);
        int rounds = ByteIO.getU8(b);
        int nextGameId = ByteIO.getU8(b);
        int durationTicks = ByteIO.getU16(b);
        int count = ByteIO.getU8(b);
        List<BoardEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            entries.add(new BoardEntry(ByteIO.getU8(b), ByteIO.getI16(b), ByteIO.getI16(b)));
        }
        return new BoardState(round, rounds, nextGameId, durationTicks, entries);
    }

    public static void encodeMinigameIntro(ByteBuffer b, MinigameIntro m) {
        ByteIO.putU8(b, m.gameId());
        ByteIO.putU16(b, m.durationTicks());
    }

    public static MinigameIntro decodeMinigameIntro(ByteBuffer b) {
        return new MinigameIntro(ByteIO.getU8(b), ByteIO.getU16(b));
    }

    public static void encodeMinigameStart(ByteBuffer b, MinigameStart m) {
        ByteIO.putU8(b, m.gameId());
        ByteIO.putU16(b, m.countdownTicks());
        putU8List(b, m.seatPlayerIds());
    }

    public static MinigameStart decodeMinigameStart(ByteBuffer b) {
        return new MinigameStart(ByteIO.getU8(b), ByteIO.getU16(b), getU8List(b));
    }

    public static void encodeMinigameEnd(ByteBuffer b, MinigameEnd m) {
        ByteIO.putU8(b, m.gameId());
        ByteIO.putU16(b, m.durationTicks());
        ByteIO.putU8(b, m.entries().size());
        for (EndEntry e : m.entries()) {
            ByteIO.putU8(b, e.id());
            ByteIO.putU8(b, e.placement());
            ByteIO.putI16(b, e.points());
            ByteIO.putI16(b, e.total());
        }
    }

    public static MinigameEnd decodeMinigameEnd(ByteBuffer b) {
        int gameId = ByteIO.getU8(b);
        int durationTicks = ByteIO.getU16(b);
        int count = ByteIO.getU8(b);
        List<EndEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            entries.add(new EndEntry(ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getI16(b), ByteIO.getI16(b)));
        }
        return new MinigameEnd(gameId, durationTicks, entries);
    }

    public static void encodeSessionEnd(ByteBuffer b, SessionEnd m) {
        ByteIO.putU16(b, m.durationTicks());
        ByteIO.putU8(b, m.entries().size());
        for (FinalEntry e : m.entries()) {
            ByteIO.putU8(b, e.id());
            ByteIO.putI16(b, e.total());
            ByteIO.putU8(b, e.finalPlace());
        }
    }

    public static SessionEnd decodeSessionEnd(ByteBuffer b) {
        int durationTicks = ByteIO.getU16(b);
        int count = ByteIO.getU8(b);
        List<FinalEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            entries.add(new FinalEntry(ByteIO.getU8(b), ByteIO.getI16(b), ByteIO.getU8(b)));
        }
        return new SessionEnd(durationTicks, entries);
    }

    public static void encodePlayerStatus(ByteBuffer b, PlayerStatus m) {
        ByteIO.putU8(b, m.id());
        ByteIO.putU8(b, m.connected() ? 1 : 0);
    }

    public static PlayerStatus decodePlayerStatus(ByteBuffer b) {
        return new PlayerStatus(ByteIO.getU8(b), ByteIO.getU8(b) != 0);
    }

    // u8 count followed by count u8 values
    private static void putU8List(ByteBuffer b, List<Integer> values) {
        ByteIO.putU8(b, values.size());
        for (int v : values) ByteIO.putU8(b, v);
    }

    private static List<Integer> getU8List(ByteBuffer b) {
        int count = ByteIO.getU8(b);
        List<Integer> values = new ArrayList<>(count);
        for (int i = 0; i < count; i++) values.add(ByteIO.getU8(b));
        return values;
    }
}
