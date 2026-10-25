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
        assertEquals(Map.of(0, 1, 1, 2, 2, 3, 3, 4), pl);
        for (int p = 0; p < 4; p++) assertTrue(game.car(p).finished, "car " + p);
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

    @Test void lostInputIsSkippedAndStarvationRepeats() {
        start(1);
        for (int i = 0; i < COUNTDOWN; i++) game.tick(++ctx.tick);
        assertEquals(0, game.starved, "no inputs during the countdown is not starvation (E-NET-5)");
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

    @Test void tyresRaceIsFiveLapsAnnouncesTyresAndServesPitStops() {
        start(1, "--tyres=on");
        assertEquals(evogen.server.ServerConfig.TYRE_LAPS, game.laps());
        FakeContext.Sent trackEvent = ctx.last(MsgType.EVENT);
        ByteBuffer ev = trackEvent.payload();
        assertEquals(RaceCodec.EV_TRACK, ev.get());
        int[] info = RaceCodec.readTrack(ev);
        assertEquals(RaceCodec.TRACK_TYRES, info[2] & RaceCodec.TRACK_TYRES);
        Track t = RaceCodec.trackOf(info);
        assertTrue(game.maxDurationTicks() > RaceGame.MAX_DURATION_TICKS, "a longer race gets more time");
        for (int k = 0; k < COUNTDOWN + 1; k++) {
            send(0, 0);
            game.tick(++ctx.tick);
        }
        CarState c = game.car(0);
        c.x = t.pitBoxX << 16;
        c.y = t.pitBoxY << 16;
        c.speed = 0;
        c.tyreWear = 30_000;
        for (int k = 0; k < evogen.common.game.race.CarSim.PIT_STOP_TICKS; k++) {
            send(0, 0);
            game.tick(++ctx.tick);
        }
        assertEquals(0, game.car(0).tyreWear, "new tyres");
        assertEquals(1, game.pitStops(0));
        assertTrue(ctx.log.stream().anyMatch(l -> l.contains("pit stop 1")), ctx.log.toString());
    }

    @Test void withoutTyresTheTrackEventIsUnchanged() {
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
        int[][] expected = {{3, 2, 4}, {2, 3, 3}, {1, 4, 2}};
        for (int i = 0; i < 3; i++) assertArrayEquals(expected[i], outs.get(i), "elimination " + i + ": {id, lap, position}");
        assertTrue(game.car(0).finished);
        for (int p = 1; p < 4; p++) {
            assertTrue(game.eliminated(p));
            assertFalse(game.car(p).finished, "an eliminated car never finishes");
        }
        assertEquals(Map.of(0, 1, 1, 2, 2, 3, 3, 4), game.placements(), "elimination order reversed");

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

    // --- E-NET-3: redundant inputs under loss ---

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

    // --- E-GAME-7: kart mode, server-decided items ---

    @Test void nobodyLearnsAnotherDriversItemBeforeItIsUsed() {
        int cars = 4;
        start(cars, "--mode=kart", "--laps=3", "--seed=3");
        ByteBuffer snap = ByteBuffer.allocate(2048), again = ByteBuffer.allocate(2048);
        int checkedFrom = 0;
        for (int t = 0; t < 30 * 150 && !game.isComplete(); t++) {
            for (int p = 0; p < cars; p++) send(p, autopilot(p) | (ctx.tick % 45 == p ? Buttons.ACTION : 0));
            game.tick(++ctx.tick);
            // every EVENT sent this tick: ITEM_GOT only ever goes to the driver who picked the item up
            for (int i = checkedFrom; i < ctx.sent.size(); i++) {
                FakeContext.Sent s = ctx.sent.get(i);
                if (s.type() != MsgType.EVENT) continue;
                ByteBuffer ev = s.payload();
                if (ev.get() != RaceCodec.EV_ITEM_GOT) continue;
                int owner = ev.get() & 0xFF;
                assertNotEquals(FakeContext.BROADCAST, s.to(), "ITEM_GOT is never broadcast");
                assertEquals(owner, s.to(), "ITEM_GOT goes to its owner only");
            }
            checkedFrom = ctx.sent.size();
            // a snapshot for one viewer is byte-for-byte the same whatever item a rival holds
            if (t % 15 != 0) continue;
            for (int rival = 0; rival < cars; rival++) {
                CarState r = game.car(rival);
                int real = r.item;
                for (int viewer = 0; viewer < cars; viewer++) {
                    if (viewer == rival) continue;
                    snap.clear();
                    game.writeSnapshotFor(viewer, ctx.tick, snap);
                    r.item = real == evogen.common.game.race.KartItems.OIL ? evogen.common.game.race.KartItems.SHIELD
                            : evogen.common.game.race.KartItems.OIL;
                    again.clear();
                    game.writeSnapshotFor(viewer, ctx.tick, again);
                    r.item = real;
                    assertEquals(snap.flip(), again.flip(), "viewer " + viewer + " cannot see what car " + rival + " holds");
                }
            }
        }
        assertTrue(game.itemsGot() > 0, "boxes were driven through");
        assertTrue(game.itemsUsed() > 0, "and items used");
    }
}
