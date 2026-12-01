package evogen.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import evogen.common.game.PlayerInfo;
import evogen.common.game.SessionCodec;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.RaceStart;
import evogen.common.game.race.RaceSnapshot;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.net.MsgType;
import static org.junit.jupiter.api.Assertions.*;

class RaceGameTest {
    private static final int COUNTDOWN = 90;
    private final Track track = Tracks.NEON_LOOP;
    private FakeContext ctx;
    private RaceGame game;
    private final int[] seq = new int[evogen.common.game.GameConstants.MAX_PLAYERS];
    private final int[] target = new int[evogen.common.game.GameConstants.MAX_PLAYERS];

    {
        java.util.Arrays.fill(target, 1);
    }

    private void start(int players, String... args) {
        start(WeekendPart.RACE, 0, players, args);
    }

    private void start(WeekendPart part, int durationTicks, int players, String... args) {
        ctx = new FakeContext(args);
        game = new RaceGame(part, 0);
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < players; i++) seats.add(new PlayerInfo(i, "P" + i, 0, i, false, true));
        game.onStart(ctx, seats, COUNTDOWN, durationTicks);
    }

    private void send(int p, int buttons) {
        ByteBuffer b = ByteBuffer.allocate(8);
        RaceCodec.writeInput(b, new int[] {seq[p]}, new int[] {buttons}, 1);
        seq[p] = (seq[p] + 1) & 0xFFFF;
        b.flip();
        game.onMessage(p, MsgType.INPUT_CMD, b);
    }

    private int autopilot(int p) {
        CarState s = game.car(p);
        double px = s.x / 65536.0, py = s.y / 65536.0;
        double tx = track.xs[target[p]], ty = track.ys[target[p]];
        if (Math.hypot(tx - px, ty - py) < 45) {
            target[p] = (target[p] + 1) % track.xs.length;
            tx = track.xs[target[p]];
            ty = track.ys[target[p]];
        }
        double want = Math.atan2(ty - py, tx - px);
        double have = s.heading / 65536.0 * 2 * Math.PI;
        double err = Math.atan2(Math.sin(want - have), Math.cos(want - have));
        int b = 0;
        if (err > 0.06) b |= Buttons.LEFT; else if (err < -0.06) b |= Buttons.RIGHT;
        boolean lazy = ctx.tick % 10 < p;
        if ((Math.abs(err) < 0.9 || s.speed < (3 << 16)) && !lazy) b |= Buttons.THROTTLE;
        else if (Math.abs(err) >= 0.9) b |= Buttons.BRAKE;
        return b;
    }

    private void run(int players, int maxTicks) {
        for (int t = 0; t < maxTicks && !game.isComplete(); t++) {
            for (int p = 0; p < players; p++) send(p, autopilot(p));
            game.tick(++ctx.tick);
        }
    }

    @Test void fourCarsFinishInOrder() {
        start(4);
        run(4, 30 * 150);
        assertTrue(game.isComplete());
        Map<Integer, Integer> pl = game.placements();
        for (int p = 0; p < 4; p++) assertTrue(game.car(p).finished, "car " + p);
        // places follow the finish ticks; the never-lazy car wins and the laziest is last (cars 1 and 2, lifting
        // 1 and 2 ticks in 10, are close enough for first-lap contact to decide between them)
        for (int p = 0; p < 4; p++) {
            for (int q = 0; q < 4; q++) {
                if (game.finishTickOf(p) < game.finishTickOf(q)) assertTrue(pl.get(p) < pl.get(q), p + " finished before " + q);
            }
        }
        assertEquals(1, pl.get(0));
        assertEquals(4, pl.get(3));
    }

    @Test void inputsAreIgnoredDuringCountdown() {
        start(1);
        CarState before = new CarState();
        before.copyFrom(game.car(0));
        for (int t = 0; t < COUNTDOWN - 5; t++) {
            send(0, Buttons.THROTTLE);
            game.tick(++ctx.tick);
        }
        assertTrue(game.car(0).sameAs(before));
        assertEquals(RaceSnapshot.PHASE_COUNTDOWN, game.phase());
    }

    @Test void timeCapEndsTheRaceWithProgressPlacements() {
        start(2);
        for (int t = 0; t < 400; t++) {
            send(0, autopilot(0));
            send(1, 0);
            game.tick(++ctx.tick);
        }
        assertFalse(game.isComplete());
        Map<Integer, Integer> pl = game.placements();
        assertEquals(1, pl.get(0), "the car that drove is ahead");
        assertEquals(2, pl.get(1));
        assertEquals(RaceGame.MAX_DURATION_TICKS, game.maxDurationTicks());
    }

    @Test void jumpStartIsPenalisedAndAReactionIsReported() {
        start(2);
        for (int i = 0; i < COUNTDOWN; i++) {
            // car 0 holds the throttle through the last second of the lights; car 1 waits for lights out
            send(0, i >= COUNTDOWN - 30 ? Buttons.THROTTLE : 0);
            send(1, 0);
            game.tick(++ctx.tick);
        }
        for (int i = 0; i < 10; i++) {
            send(0, Buttons.THROTTLE);
            send(1, i >= 6 ? Buttons.THROTTLE : 0);
            game.tick(++ctx.tick);
        }
        assertEquals(RaceStart.JUMP_PENALTY_TICKS, game.startPenalty(0));
        assertEquals(0, game.startPenalty(1));
        List<int[]> starts = ctx.sent.stream().filter(x -> x.type() == MsgType.EVENT && x.body()[1] == RaceCodec.EV_START)
                .map(x -> { ByteBuffer b = ByteBuffer.wrap(x.body()); b.get(); b.get(); return RaceCodec.readStart(b); }).toList();
        assertEquals(2, starts.size(), "one verdict a driver");
        assertTrue(starts.stream().anyMatch(v -> v[0] == 0 && v[1] == RaceCodec.START_JUMPED));
        assertTrue(starts.stream().anyMatch(v -> v[0] == 1 && v[1] > 0 && v[1] < 30), "car 1's reaction in ticks");
    }

    @Test void lostInputIsSkippedAndStarvationRepeats() {
        start(1);
        for (int i = 0; i < COUNTDOWN; i++) game.tick(++ctx.tick);
        assertEquals(0, game.starved, "no inputs during the countdown is not starvation");
        seq[0] = 0;
        send(0, 1);
        seq[0] = 2;
        send(0, 1);
        game.tick(++ctx.tick);
        assertEquals(0, game.lastProcessed(0));
        game.tick(++ctx.tick);
        assertEquals(2, game.lastProcessed(0), "jumps to the oldest buffered input");
        assertEquals(1, game.skipped);
        game.tick(++ctx.tick);
        assertEquals(1, game.starved);
    }

    @Test void snapshotUsesDeltaOnlyAfterAnAck() {
        start(2);
        game.tick(++ctx.tick);
        ByteBuffer out = ByteBuffer.allocate(512);
        game.writeSnapshotFor(0, ctx.tick, out);
        out.flip();
        assertEquals(-1, out.getInt(), "nothing acked yet: full snapshot");
        int acked = ctx.tick;
        game.onSnapshotAcked(0, acked);
        game.tick(++ctx.tick);
        out.clear();
        game.writeSnapshotFor(0, ctx.tick, out);
        out.flip();
        assertEquals(acked, out.getInt());
        game.onConnectionChanged(0, true);
        out.clear();
        game.writeSnapshotFor(0, ctx.tick, out);
        out.flip();
        assertEquals(-1, out.getInt(), "after a reconnect the next snapshot is full");
    }

    @Test void quantModeNeverSendsDeltas() {
        start(2, "--snapshot-mode=quant");
        game.tick(++ctx.tick);
        game.onSnapshotAcked(0, ctx.tick);
        game.tick(++ctx.tick);
        ByteBuffer out = ByteBuffer.allocate(512);
        game.writeSnapshotFor(0, ctx.tick, out);
        out.flip();
        assertEquals(-1, out.getInt());
    }

    @Test void everyCompletedLapIsTimedAndBroadcast() {
        start(1);
        run(1, 30 * 150);
        assertTrue(game.car(0).finished);
        List<FakeContext.Sent> laps = ctx.sent.stream()
                .filter(x -> x.type() == MsgType.EVENT && x.body()[1] == RaceCodec.EV_LAP).toList();
        assertEquals(track.laps, laps.size());
        ByteBuffer last = ByteBuffer.wrap(laps.get(laps.size() - 1).body());
        assertEquals(WeekendPart.RACE.code, last.get());
        last.get();
        int[] lap = RaceCodec.readLap(last);
        assertEquals(0, lap[0]);
        assertEquals(track.laps, lap[1]);
        assertEquals(game.bestLapTicks(0), lap[3]);
        assertTrue(lap[3] <= lap[2]);
    }

    @Test void qualifyingIsTimedGhostsRankedByBestLap() {
        start(WeekendPart.QUALIFYING, 30 * 60, 2);
        assertEquals(RaceGame.QUALI_LAPS, game.laps());
        for (int t = 0; t < 30 * 80 && !game.isComplete(); t++) {
            send(0, autopilot(0));
            send(1, ctx.tick % 3 == 0 ? 0 : autopilot(1));
            game.tick(++ctx.tick);
        }
        assertTrue(game.isComplete(), "qualifying ends on the clock");
        assertFalse(game.car(0).finished, "nobody finishes in qualifying");
        assertNotEquals(SessionCodec.NO_LAP, game.bestLapTicks(0));
        assertTrue(game.bestLapTicks(0) < game.bestLapTicks(1) || game.bestLapTicks(1) == SessionCodec.NO_LAP);
        assertEquals(Map.of(0, 1, 1, 2), game.placements());
        assertTrue(game.maxDurationTicks() < RaceGame.MAX_DURATION_TICKS);
    }

    @Test void snapshotsAndEventsCarryThePartCode() {
        start(WeekendPart.QUALIFYING, 300, 1);
        FakeContext.Sent trackEvent = ctx.last(MsgType.EVENT);
        assertEquals(WeekendPart.QUALIFYING.code, trackEvent.body()[0]);
        assertEquals(RaceCodec.EV_TRACK, trackEvent.body()[1]);
    }

    @Test void sixteenCarSnapshotsFitAndDeltaIsSmaller() {
        int n = evogen.common.game.GameConstants.MAX_PLAYERS;
        start(n);
        ByteBuffer out = ByteBuffer.allocate(2048);
        long fullBytes = 0, deltaBytes = 0;
        int fulls = 0, deltas = 0, maxBytes = 0;
        int ackLag = 3;
        for (int t = 0; t < 30 * 40; t++) {
            for (int p = 0; p < n; p++) send(p, autopilot(p));
            game.tick(++ctx.tick);
            out.clear();
            game.writeSnapshotFor(0, ctx.tick, out);
            int bytes = 12 + 1 + 4 + out.position();
            maxBytes = Math.max(maxBytes, bytes);
            if (out.getInt(0) < 0) { fullBytes += bytes; fulls++; } else { deltaBytes += bytes; deltas++; }
            if (ctx.tick > ackLag) game.onSnapshotAcked(0, ctx.tick - ackLag);
        }
        assertTrue(maxBytes <= evogen.common.net.Connection.MAX_PACKET, "largest snapshot " + maxBytes + " B");
        assertTrue(deltas > 0 && fulls > 0);
        double full = fullBytes / (double) fulls, delta = deltaBytes / (double) deltas;
        System.out.printf("16 cars: full %.0f B, delta %.0f B avg, max %d B, %.1f kB/s per viewer at 30 Hz%n",
                full, delta, maxBytes, delta * 30 / 1000);
        assertTrue(delta < full, "delta " + delta + " vs full " + full);
    }

    @Test void aDryTrackEventHasNoFlagsByte() {
        start(1);
        assertEquals(4, ctx.last(MsgType.EVENT).body().length, "part, code, track, laps: no flags byte");
    }

    @Test void eliminationRemovesLastCarEachLap() {
        start(4, "--mode=elimination", "--laps=4");
        run(4, 30 * 200);
        assertTrue(game.isComplete(), "the race ends when the last rival is out");
        List<int[]> outs = new ArrayList<>();
        for (FakeContext.Sent x : ctx.ofType(MsgType.EVENT)) {
            ByteBuffer b = ByteBuffer.wrap(x.body());
            assertEquals(WeekendPart.RACE.code, b.get());
            if (b.get() == RaceCodec.EV_ELIMINATED) {
                assertEquals(FakeContext.BROADCAST, x.to());
                outs.add(RaceCodec.readEliminated(b));
            }
        }
        assertEquals(3, outs.size(), "one car out at the end of laps 2, 3 and 4");
        assertArrayEquals(new int[] {3, 2, 4}, outs.get(0), "the laziest car is out first");
        for (int i = 1; i < 3; i++) {
            assertEquals(2 + i, outs.get(i)[1], "elimination " + i + " after lap " + (2 + i));
            assertEquals(4 - i, outs.get(i)[2], "elimination " + i + " classified P" + (4 - i));
        }
        assertEquals(java.util.Set.of(1, 2), java.util.Set.of(outs.get(1)[0], outs.get(2)[0]));
        assertTrue(game.car(0).finished);
        for (int p = 1; p < 4; p++) {
            assertTrue(game.eliminated(p));
            assertFalse(game.car(p).finished, "an eliminated car never finishes");
        }
        assertEquals(Map.of(0, 1, outs.get(2)[0], 2, outs.get(1)[0], 3, 3, 4), game.placements(), "elimination order reversed");

        ByteBuffer out = ByteBuffer.allocate(512);
        game.writeSnapshotFor(0, ctx.tick, out);
        out.flip();
        out.getInt();
        out.position(4 + 1 + 2 + 2 + 1 + 4 + 4 + 2 + 4 + 1 + 1 + 1);
        assertEquals(0, out.get(), "eliminated cars are gone from the track");
    }

    @Test void eliminationIsOffByDefaultAndNeverInQualifying() {
        start(4, "--laps=3");
        run(4, 30 * 200);
        assertTrue(ctx.ofType(MsgType.EVENT).stream().noneMatch(x -> x.body()[1] == RaceCodec.EV_ELIMINATED));
        start(WeekendPart.QUALIFYING, 30 * 30, 2, "--mode=elimination");
        for (int t = 0; t < 30 * 40 && !game.isComplete(); t++) {
            for (int p = 0; p < 2; p++) send(p, autopilot(p));
            game.tick(++ctx.tick);
        }
        assertTrue(ctx.ofType(MsgType.EVENT).stream().noneMatch(x -> x.body()[1] == RaceCodec.EV_ELIMINATED));
    }

    // --- redundant inputs under loss ---

    /** One car driven for 30 s with INPUT_CMD carrying the newest {@code redundancy} inputs; lost packets never arrive. */
    private long skippedUnderLoss(int redundancy, java.util.function.IntPredicate lost) {
        start(1);
        int[] seqs = new int[RaceCodec.MAX_INPUTS], buttons = new int[RaceCodec.MAX_INPUTS];
        int[] hist = new int[30 * 30];
        ByteBuffer b = ByteBuffer.allocate(64);
        for (int t = 0; t < hist.length; t++) {
            hist[t] = autopilot(0);
            if (!lost.test(t)) {
                int n = Math.min(redundancy, t + 1);
                for (int i = 0; i < n; i++) {
                    seqs[i] = (t - i) & 0xFFFF;
                    buttons[i] = hist[t - i];
                }
                b.clear();
                RaceCodec.writeInput(b, seqs, buttons, n);
                b.flip();
                game.onMessage(0, MsgType.INPUT_CMD, b);
            }
            game.tick(++ctx.tick);
        }
        return game.skipped;
    }

    @Test void twentyPercentLossWithRedundancyThreeSkipsNothing() {
        assertEquals(0, skippedUnderLoss(3, t -> t % 5 == 2), "every 5th packet lost (20 %)");
        assertTrue(skippedUnderLoss(1, t -> t % 5 == 2) > 100, "without redundancy every loss is a skipped input");
    }

    @Test void randomTwentyPercentLossOnlySkipsWhenAllCopiesAreLost() {
        java.util.SplittableRandom r = new java.util.SplittableRandom(20);
        boolean[] lost = new boolean[30 * 30];
        for (int i = 0; i < lost.length; i++) lost[i] = r.nextInt(100) < 20;
        int allCopiesLost = 0;
        for (int i = 0; i + 2 < lost.length; i++) if (lost[i] && lost[i + 1] && lost[i + 2]) allCopiesLost++;
        long skipped3 = skippedUnderLoss(3, t -> lost[t]);
        long skipped1 = skippedUnderLoss(1, t -> lost[t]);
        System.out.printf("random 20 %% loss, 900 ticks: skipped %d with redundancy 3 (%d inputs lost in all 3 copies), %d with redundancy 1%n",
                skipped3, allCopiesLost, skipped1);
        assertTrue(skipped3 <= allCopiesLost, "a skip needs every copy of an input lost");
        assertTrue(skipped1 > 10 * Math.max(1, skipped3));
    }

    @Test void inputCmdAcceptsUpToEightInputs() {
        start(1);
        ByteBuffer b = ByteBuffer.allocate(64);
        int[] s = {7, 6, 5, 4, 3, 2, 1, 0}, bt = new int[8];
        RaceCodec.writeInput(b, s, bt, 8);
        b.flip();
        int[] os = new int[RaceCodec.MAX_INPUTS], ob = new int[RaceCodec.MAX_INPUTS];
        assertEquals(8, RaceCodec.readInput(b, os, ob));
        assertEquals(0, os[7]);
    }

    @Test void customTrackDataIsSentBeforeTheTrackEvent() throws Exception {
        evogen.common.game.race.TrackFile.Data d = evogen.common.game.race.TrackFile.parse(
                java.nio.file.Files.readString(java.nio.file.Path.of("..", "tracks", "kidney.trk")));
        int id = evogen.common.game.race.Tracks.registerNew(d);
        ctx = new FakeContext();
        game = new RaceGame(WeekendPart.RACE, id);
        game.onStart(ctx, List.of(new PlayerInfo(0, "P0", 0, 0, false, true)), COUNTDOWN, 0);
        assertEquals(MsgType.TRACK_DATA, ctx.sent.get(0).type(), "data first");
        assertEquals(evogen.common.net.Connection.CH_SESSION, ctx.sent.get(0).channel());
        Object[] r = evogen.common.game.race.TrackFile.decode(ByteBuffer.wrap(ctx.sent.get(0).body()));
        assertEquals(id, r[0]);
        assertTrue(((evogen.common.game.race.TrackFile.Data) r[1]).sameAs(d));
        assertEquals(MsgType.EVENT, ctx.sent.get(1).type());
        game.onConnectionChanged(0, true);
        assertEquals(MsgType.TRACK_DATA, ctx.sent.get(2).type(), "a reconnecting driver gets the data again");
        assertEquals(d.laps(), game.laps());
    }

    @Test void damageIsOptionalAndNeverInQualifying() {
        start(1, "--damage=on");
        ByteBuffer ev = ctx.last(MsgType.EVENT).payload();
        assertEquals(RaceCodec.EV_TRACK, ev.get());
        assertTrue(RaceCodec.trackOf(RaceCodec.readTrack(ev)).damage, "the client builds the track with the rule");
        start(WeekendPart.QUALIFYING, 300, 1, "--damage=on");
        ev = ctx.last(MsgType.EVENT).payload();
        ev.get();
        assertFalse(RaceCodec.trackOf(RaceCodec.readTrack(ev)).damage, "qualifying is about a clean lap");
        assertFalse(evogen.server.ServerConfig.defaults().damage(), "off by default");
    }

    @Test void wetWeatherIsAnnouncedAndUsed() {
        start(1, "--weather=wet");
        assertEquals(Track.WET, game.weather());
        ByteBuffer ev = ctx.last(MsgType.EVENT).payload();
        assertEquals(RaceCodec.EV_TRACK, ev.get());
        Track t = RaceCodec.trackOf(RaceCodec.readTrack(ev));
        assertTrue(t.wet(), "the client builds the wet track");
        start(1);
        assertEquals(Track.DRY, game.weather(), "dry by default");
    }

    @Test void randomWeatherIsPerTrackAndReproducible() {
        evogen.server.ServerConfig a = evogen.server.ServerConfig.parse(new String[] {"--weather=random", "--seed=5"});
        evogen.server.ServerConfig b = evogen.server.ServerConfig.parse(new String[] {"--weather=random", "--seed=5"});
        int wet = 0;
        for (int id = 0; id < 9; id++) {
            assertEquals(a.weatherFor(id), b.weatherFor(id), "same seed, same weather");
            wet += a.weatherFor(id);
        }
        int wetSeeds = 0;
        for (long seed = 0; seed < 200; seed++) {
            wetSeeds += evogen.server.ServerConfig.parse(new String[] {"--weather=random", "--seed=" + seed}).weatherFor(1);
        }
        assertTrue(wetSeeds > 40 && wetSeeds < 100, "about 35 % wet: " + wetSeeds + " / 200");
        assertThrows(IllegalArgumentException.class, () -> evogen.server.ServerConfig.parse(new String[] {"--weather=snow"}));
    }
}
