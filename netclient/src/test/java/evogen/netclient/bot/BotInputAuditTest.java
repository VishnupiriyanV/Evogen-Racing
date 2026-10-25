package evogen.netclient.bot;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import evogen.common.game.PlayerInfo;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.ReplayFile;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.net.MsgType;
import evogen.server.ReplayVerifier;
import evogen.server.ServerConfig;
import evogen.server.games.GameContext;
import evogen.server.games.InputAudit;
import evogen.server.games.RaceGame;
import static org.junit.jupiter.api.Assertions.*;

/** E-TOOL-7: the real bot brain (RaceBotBrain: prediction, delay line, RaceDriver) over a full race is never flagged, and its replay verifies. */
class BotInputAuditTest {
    private static final int CARS = 4, COUNTDOWN = 90;

    private static final class Ctx implements GameContext {
        int tick;
        final ServerConfig config;
        Ctx(String... args) { config = ServerConfig.parse(args); }
        final SplittableRandom random = new SplittableRandom(1);
        @Override public int tick() { return tick; }
        @Override public void sendTo(int playerId, int channel, int type, byte[] body, int len) { }
        @Override public void broadcast(int channel, int type, byte[] body, int len) { }
        @Override public boolean isConnected(int playerId) { return true; }
        @Override public long rttMicros(int playerId) { return 0; }
        @Override public SplittableRandom random() { return random; }
        @Override public ServerConfig config() { return config; }
        @Override public void log(String message) { }
    }

    private static ReplayFile race(String trackName) {
        return race(trackName, 3, false);
    }

    private static ReplayFile race(String trackName, int laps, boolean tyres) {
        return race(trackName, laps, tyres, false);
    }

    private static ReplayFile race(String trackName, int laps, boolean tyres, boolean wet) {
        Ctx ctx = new Ctx("--laps=" + laps, "--seed=1", "--tyres=" + (tyres ? "on" : "off"), "--weather=" + (wet ? "wet" : "dry"));
        int trackId = Tracks.idOf(trackName);
        Track base = Tracks.byId(trackId);
        Track track = base.withLaps(laps);
        if (tyres) track = track.withTyres();
        if (wet) track = track.withWeather(Track.WET);
        final RaceGame game = new RaceGame(WeekendPart.RACE, trackId);
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < CARS; i++) seats.add(new PlayerInfo(i, "Bot " + i, 0, i, true, true));
        game.onStart(ctx, seats, COUNTDOWN, 0);
        RaceBotBrain[] brains = new RaceBotBrain[CARS];
        BotActions[] acts = new BotActions[CARS];
        int[] grid = new int[CARS];
        for (int i = 0; i < CARS; i++) grid[i] = i;
        ByteBuffer snap = ByteBuffer.allocate(1200);
        for (int i = 0; i < CARS; i++) {
            final int id = i;
            final SplittableRandom rnd = new SplittableRandom(42 + i);
            brains[i] = new RaceBotBrain(WeekendPart.RACE.code);
            brains[i].begin(i, grid);
            acts[i] = new BotActions() {
                @Override public void sendInput(byte[] body, int len) {
                    ByteBuffer b = ByteBuffer.wrap(body, 1, len - 1);   // strip the part byte, as Session does
                    game.onMessage(id, MsgType.INPUT_CMD, b);
                }
                @Override public SplittableRandom random() { return rnd; }
            };
            ByteBuffer ev = ByteBuffer.allocate(8);
            RaceCodec.writeTrack(ev, trackId, track.laps, RaceCodec.trackFlags(track));
            ev.flip();
            brains[i].onMessage(MsgType.EVENT, ev, acts[i]);
        }
        for (int t = 0; t < game.maxDurationTicks() && !game.isComplete(); t++) {
            for (int p = 0; p < CARS; p++) {
                snap.clear();
                snap.putInt(ctx.tick);
                game.writeSnapshotFor(p, ctx.tick, snap);
                snap.flip();
                brains[p].onMessage(MsgType.SNAPSHOT, snap, acts[p]);
                brains[p].onTick(acts[p]);
            }
            game.tick(++ctx.tick);
        }
        assertTrue(game.isComplete(), trackName + " race completes");
        if (tyres) for (int i = 0; i < CARS; i++) assertEquals(1, game.pitStops(i), "bot " + i + " made its pit stop");
        return game.replay();
    }

    @Test void botsAreNotFlaggedOnNeonLoopOrMonza() {
        for (String track : new String[] {"neon", "monza"}) {
            ReplayFile f = race(track);
            ReplayVerifier.Report r = ReplayVerifier.verify(f);
            assertTrue(r.matches(), track + ": " + r.mismatches());
            assertTrue(r.flags().isEmpty(), track + ": " + r.flags());
            int worst = 0;
            for (int s = 0; s < f.cars(); s++) {
                InputAudit.Stream st = new InputAudit.Stream(f.grid[s]);
                for (int t = 0; t < f.ticks; t++) st.feed(f.value(s, t));
                worst = Math.max(worst, st.maxChangesPerSecond());
            }
            System.out.printf("bots %s: %d ticks, busiest second %d changes (limit %d sustained)%n", track, f.ticks, worst,
                    InputAudit.MAX_CHANGES_PER_SECOND);
        }
    }

    @Test void botsPitWithTyresOnAndTheReplayStillVerifies() {
        ReplayFile f = race("neon", 4, true);
        assertEquals(ReplayFile.RULE_TYRES, f.flags);
        ReplayFile back = ReplayFile.read(ByteBuffer.wrap(f.toBytes()));
        ReplayVerifier.Report r = ReplayVerifier.verify(back);
        assertTrue(r.matches(), "tyres: " + r.mismatches());
        assertTrue(r.flags().isEmpty(), "tyres: " + r.flags());
    }

    @Test void wetRaceReplayStillVerifies() {
        ReplayFile f = race("monza", 2, false, true);
        assertEquals(ReplayFile.RULE_WET, f.flags);
        ReplayVerifier.Report r = ReplayVerifier.verify(ReplayFile.read(ByteBuffer.wrap(f.toBytes())));
        assertTrue(r.matches(), "wet: " + r.mismatches());
    }
}
