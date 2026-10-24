package evogen.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.ReplayFile;
import evogen.common.game.race.ReplaySim;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.net.MsgType;
import static org.junit.jupiter.api.Assertions.*;

/** E-TOOL-5: a race recorded by RaceGame and re-run by ReplaySim ends bit-identical. */
class RaceReplayTest {
    private static final int COUNTDOWN = 90;
    private static final int START_TICK = 5000;

    private FakeContext ctx;
    private RaceGame game;
    private Track track;
    private final int[] seq = new int[GameConstants.MAX_PLAYERS];
    private final int[] target = new int[GameConstants.MAX_PLAYERS];

    private void start(WeekendPart part, int trackId, int players, int durationTicks, String... args) {
        ctx = new FakeContext(args);
        ctx.tick = START_TICK;
        track = Tracks.byId(trackId);
        Arrays.fill(target, 1);
        game = new RaceGame(part, trackId);
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < players; i++) seats.add(new PlayerInfo(players - 1 - i, "P" + i, 0, i, true, true));
        game.onStart(ctx, seats, COUNTDOWN, durationTicks);
    }

    private void send(int p, int buttons) {
        ByteBuffer b = ByteBuffer.allocate(8);
        RaceCodec.writeInput(b, new int[] {seq[p]}, new int[] {buttons}, 1);
        seq[p] = (seq[p] + 1) & 0xFFFF;
        b.flip();
        game.onMessage(p, MsgType.INPUT_CMD, b);
    }

    /** Steers at the next centreline point; ACTION always held so DRS opens wherever the server allows it. */
    private int autopilot(int p) {
        CarState s = game.car(p);
        double px = s.x / 65536.0, py = s.y / 65536.0;
        double tx = track.xs[target[p]], ty = track.ys[target[p]];
        for (int k = 0; k < 4 && Math.hypot(tx - px, ty - py) < 60; k++) {
            target[p] = (target[p] + 1) % track.xs.length;
            tx = track.xs[target[p]];
            ty = track.ys[target[p]];
        }
        double want = Math.atan2(ty - py, tx - px);
        double have = s.heading / 65536.0 * 2 * Math.PI;
        double err = Math.atan2(Math.sin(want - have), Math.cos(want - have));
        int b = Buttons.ACTION;
        if (err > 0.06) b |= Buttons.LEFT; else if (err < -0.06) b |= Buttons.RIGHT;
        boolean lazy = ctx.tick % 10 < p % 4;
        if ((Math.abs(err) < 0.9 || s.speed < (2 << 16)) && !lazy) b |= Buttons.THROTTLE;
        else if (Math.abs(err) >= 0.9) b |= Buttons.BRAKE;
        return b;
    }

    private int run(int players, int maxTicks) {
        int t = 0;
        for (; t < maxTicks && !game.isComplete(); t++) {
            for (int p = 0; p < players; p++) {
                if (p == 1 && t % 7 == 3) continue;          // a lost input: the server skips or repeats
                if (ctx.disconnected.contains(p)) continue;
                send(p, autopilot(p));
            }
            if (t == 1500) ctx.disconnected.add(players - 1);  // one driver drops: zero input from here on
            game.tick(++ctx.tick);
        }
        return t;
    }

    private ReplaySim replayAndCheck(int players) {
        byte[] bytes = game.replay().toBytes();
        ReplayFile file = ReplayFile.read(ByteBuffer.wrap(bytes));
        ReplaySim sim = new ReplaySim(file);
        sim.runToEnd();
        for (int id = 0; id < players; id++) {
            assertEquals(game.car(id).hash(), sim.car(id).hash(), "car " + id + " final state");
            assertEquals(game.bestLapTicks(id), sim.bestLapTicks(id), "car " + id + " best lap");
            ReplayFile.Result logged = file.resultFor(id);
            assertEquals(logged.hash(), sim.car(id).hash());
            assertEquals(logged.finishTick(), sim.finishTick(id), "car " + id + " finish tick");
        }
        assertEquals(game.placements(), sim.placements());
        assertArrayEquals(file.results, sim.results());
        return sim;
    }

    @Test void fourCarRaceOnNeonLoopReplaysExactly() {
        start(WeekendPart.RACE, 0, 4, 0, "--laps=3");
        int ticks = run(4, RaceGame.MAX_DURATION_TICKS);
        assertTrue(game.isComplete(), "race finished in " + ticks + " ticks");
        ReplaySim sim = replayAndCheck(4);
        int finished = 0;
        for (int id = 0; id < 4; id++) if (sim.finishTick(id) >= 0) finished++;
        assertTrue(finished >= 3, "the connected cars finish");
        System.out.printf("replay neon 3 laps 4 cars: %d ticks, %d bytes%n", game.replay().ticks, game.replay().encodedSize());
    }

    @Test void fourCarRaceOnMonzaReplaysExactly() {
        start(WeekendPart.RACE, Tracks.idOf("monza"), 4, 0, "--laps=3");
        int ticks = run(4, RaceGame.MAX_DURATION_TICKS);
        replayAndCheck(4);
        System.out.printf("replay monza 3 laps 4 cars: %d ticks (complete %b), %d bytes%n", ticks, game.isComplete(),
                game.replay().encodedSize());
    }

    @Test void qualifyingReplaysBestLapsAndGrid() {
        int duration = 30 * 60;
        start(WeekendPart.QUALIFYING, 0, 4, duration);
        run(4, game.maxDurationTicks());
        ReplaySim sim = replayAndCheck(4);
        assertNotEquals(evogen.common.game.SessionCodec.NO_LAP, sim.bestLapTicks(0), "a lap was timed");
    }
}
