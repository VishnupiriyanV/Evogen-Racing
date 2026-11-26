package evogen.common.game;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import evogen.common.net.ByteIO;

public final class SessionCodec {
    public static final int REASON_QUIT = 0;
    public static final int REASON_TIMEOUT = 1;
    public static final int REASON_KICKED = 2;
    public static final int REASON_SHUTDOWN = 3;

    /** The cookie (16 bytes as two u64 halves) is zero on the first try, then the one from CHALLENGE. */
    public record JoinReq(long token, int playerId, long cookieHi, long cookieLo) {
        public JoinReq(long token, int playerId) { this(token, playerId, 0, 0); }
    }

    /** CHALLENGE (0x05): the server's stateless cookie for this address. */
    public record Challenge(long cookieHi, long cookieLo) {}

    /** JOIN_REQ body: token u32, playerId u8, cookie bytes[16]. */
    public static final int JOIN_REQ_BYTES = 4 + 1 + 16;
    public static final int CHALLENGE_BYTES = 16;

    public record JoinAck(int playerId, long serverTick, int tickHz) {}

    public static final int NO_LAP = 0xFFFF;

    public record SessionStart(int rounds, List<Integer> trackIds, List<PlayerInfo> players) {}

    public record StandingsEntry(int id, int points, int lastDelta) {}

    public record Standings(int round, int rounds, int nextTrackId, int durationTicks, List<StandingsEntry> entries) {}

    /**
     * weather: 0 dry, 1 wet. timeOfDay: {@link #NIGHT}, {@link #DAY} or {@link #DUSK}; purely visual, never part
     * of the simulation. Both are appended and absent from older servers (dry, night).
     */
    public record PartStart(int part, int trackId, int laps, int countdownTicks, int durationTicks, List<Integer> grid,
                            int weather, int timeOfDay) {
        public PartStart(int part, int trackId, int laps, int countdownTicks, int durationTicks, List<Integer> grid) {
            this(part, trackId, laps, countdownTicks, durationTicks, grid, 0, NIGHT);
        }

        public PartStart(int part, int trackId, int laps, int countdownTicks, int durationTicks, List<Integer> grid,
                         int weather) {
            this(part, trackId, laps, countdownTicks, durationTicks, grid, weather, NIGHT);
        }
    }

    /** Time of day on track (the PART_START byte). */
    public static final int NIGHT = 0, DAY = 1, DUSK = 2;

    public record ResultEntry(int id, int placement, int points, int total, int bestLapTicks) {}

    public record PartEnd(int part, int trackId, int durationTicks, List<ResultEntry> entries) {}

    public record FinalEntry(int id, int total, int finalPlace) {}

    public record SessionEnd(int durationTicks, List<FinalEntry> entries) {}

    public record PlayerStatus(int id, boolean connected) {}

    private SessionCodec() {}

    public static void encodeJoinReq(ByteBuffer b, JoinReq m) {
        ByteIO.putU32(b, m.token());
        ByteIO.putU8(b, m.playerId());
        b.putLong(m.cookieHi());
        b.putLong(m.cookieLo());
    }

    public static JoinReq decodeJoinReq(ByteBuffer b) {
        return new JoinReq(ByteIO.getU32(b), ByteIO.getU8(b), b.getLong(), b.getLong());
    }

    public static void encodeChallenge(ByteBuffer b, Challenge m) {
        b.putLong(m.cookieHi());
        b.putLong(m.cookieLo());
    }

    public static Challenge decodeChallenge(ByteBuffer b) {
        return new Challenge(b.getLong(), b.getLong());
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
        putU8List(b, m.trackIds());
        ByteIO.putU8(b, m.players().size());
        for (PlayerInfo p : m.players()) p.write(b);
    }

    public static SessionStart decodeSessionStart(ByteBuffer b) {
        int rounds = ByteIO.getU8(b);
        List<Integer> trackIds = getU8List(b);
        int count = ByteIO.getU8(b);
        List<PlayerInfo> players = new ArrayList<>(count);
        for (int i = 0; i < count; i++) players.add(PlayerInfo.read(b));
        return new SessionStart(rounds, trackIds, players);
    }

    public static void encodeStandings(ByteBuffer b, Standings m) {
        ByteIO.putU8(b, m.round());
        ByteIO.putU8(b, m.rounds());
        ByteIO.putU8(b, m.nextTrackId());
        ByteIO.putU16(b, m.durationTicks());
        ByteIO.putU8(b, m.entries().size());
        for (StandingsEntry e : m.entries()) {
            ByteIO.putU8(b, e.id());
            ByteIO.putI16(b, e.points());
            ByteIO.putI16(b, e.lastDelta());
        }
    }

    public static Standings decodeStandings(ByteBuffer b) {
        int round = ByteIO.getU8(b);
        int rounds = ByteIO.getU8(b);
        int nextTrackId = ByteIO.getU8(b);
        int durationTicks = ByteIO.getU16(b);
        int count = ByteIO.getU8(b);
        List<StandingsEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            entries.add(new StandingsEntry(ByteIO.getU8(b), ByteIO.getI16(b), ByteIO.getI16(b)));
        }
        return new Standings(round, rounds, nextTrackId, durationTicks, entries);
    }

    public static void encodePartStart(ByteBuffer b, PartStart m) {
        ByteIO.putU8(b, m.part());
        ByteIO.putU8(b, m.trackId());
        ByteIO.putU8(b, m.laps());
        ByteIO.putU16(b, m.countdownTicks());
        ByteIO.putU16(b, m.durationTicks());
        putU8List(b, m.grid());
        // appended only when needed, so a dry night PART_START is byte-for-byte the old message; the fields are
        // positional, so weather is written whenever the time of day follows it
        if (m.weather() != 0 || m.timeOfDay() != NIGHT) ByteIO.putU8(b, m.weather());
        if (m.timeOfDay() != NIGHT) ByteIO.putU8(b, m.timeOfDay());
    }

    public static PartStart decodePartStart(ByteBuffer b) {
        int part = ByteIO.getU8(b), track = ByteIO.getU8(b), laps = ByteIO.getU8(b);
        int countdown = ByteIO.getU16(b), duration = ByteIO.getU16(b);
        List<Integer> grid = getU8List(b);
        int weather = b.hasRemaining() ? ByteIO.getU8(b) : 0;
        int timeOfDay = b.hasRemaining() ? ByteIO.getU8(b) : NIGHT;
        return new PartStart(part, track, laps, countdown, duration, grid, weather, timeOfDay);
    }

    public static void encodePartEnd(ByteBuffer b, PartEnd m) {
        ByteIO.putU8(b, m.part());
        ByteIO.putU8(b, m.trackId());
        ByteIO.putU16(b, m.durationTicks());
        ByteIO.putU8(b, m.entries().size());
        for (ResultEntry e : m.entries()) {
            ByteIO.putU8(b, e.id());
            ByteIO.putU8(b, e.placement());
            ByteIO.putI16(b, e.points());
            ByteIO.putI16(b, e.total());
            ByteIO.putU16(b, e.bestLapTicks());
        }
    }

    public static PartEnd decodePartEnd(ByteBuffer b) {
        int part = ByteIO.getU8(b);
        int trackId = ByteIO.getU8(b);
        int durationTicks = ByteIO.getU16(b);
        int count = ByteIO.getU8(b);
        List<ResultEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            entries.add(new ResultEntry(ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getI16(b), ByteIO.getI16(b),
                    ByteIO.getU16(b)));
        }
        return new PartEnd(part, trackId, durationTicks, entries);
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
