package party.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.hill.ArenaSim;
import party.common.game.hill.DiscState;
import party.common.game.hill.HillCodec;
import party.common.game.race.Buttons;
import party.common.game.race.RaceCodec;
import party.common.net.MsgType;
import party.server.replay.WorldHistory;
import static org.junit.jupiter.api.Assertions.*;

class HillGameTest {
    private static final int COUNTDOWN = 90;
    private FakeContext ctx;
    private HillGame game;
    private final int[] seq = new int[4];

    private void start(int players) {
        ctx = new FakeContext();
        game = new HillGame();
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < players; i++) seats.add(new PlayerInfo(i, "P" + i, 0, i, false, true));
        game.onStart(ctx, seats, COUNTDOWN);
    }

    private void send(int p, int buttons) {
        ByteBuffer b = ByteBuffer.allocate(8);
        RaceCodec.writeInput(b, new int[] {seq[p]}, new int[] {buttons}, 1);
        seq[p] = (seq[p] + 1) & 0xFFFF;
        b.flip();
        game.onMessage(p, MsgType.INPUT_CMD, b);
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) game.tick(++ctx.tick);
    }

    private void toRunning() {
        ticks(COUNTDOWN + 1);
        assertEquals(HillCodec.PHASE_RUNNING, game.phase());
    }

    private void put(int id, int px, int py) {
        DiscState d = game.disc(id);
        d.x = px << 16;
        d.y = py << 16;
        d.vx = d.vy = 0;
    }

    @Test void discsAreFrozenDuringTheCountdown() {
        start(2);
        int x = game.disc(0).x;
        for (int i = 0; i < 30; i++) {
            send(0, Buttons.LEFT);
            ticks(1);
        }
        assertEquals(x, game.disc(0).x);
        assertEquals(HillCodec.PHASE_COUNTDOWN, game.phase());
    }

    @Test void scoresOnlyWhenAloneInTheZone() {
        start(3);
        toRunning();
        put(0, 480, 260);
        ticks(10);
        assertEquals(10, game.disc(0).score);
        assertEquals(0, game.disc(1).score);
        // a second player in the zone contests it: nobody scores
        put(1, 480 + 60, 260);
        ticks(10);
        assertEquals(10, game.disc(0).score);
        assertEquals(0, game.disc(1).score);
        // player 0 leaves: player 1 is alone now
        put(0, 480, 260 + 160);
        ticks(5);
        assertEquals(10, game.disc(0).score);
        assertEquals(5, game.disc(1).score);
    }

    @Test void zoneShrinksOnSchedule() {
        start(2);
        toRunning();
        ticks(899);
        assertEquals(ArenaSim.zoneRadius(900), game.zoneRadius());
        assertEquals(85 << 16, game.zoneRadius());
        put(0, 480 + 100, 260); // inside the starting zone, outside the half-time zone
        ticks(1);
        assertEquals(0, game.disc(0).score);
        ticks(ArenaSim.ROUND_TICKS - 900);
        assertEquals(ArenaSim.ZONE_END_RADIUS << 16, game.zoneRadius());
    }

    @Test void fallingOffCostsThreePointsAndRespawnsAfterOneSecond() {
        start(2);
        toRunning();
        DiscState d = game.disc(1);
        d.score = 10;
        put(1, 480 + ArenaSim.ARENA_RADIUS - 3, 260);
        d.vx = 4 << 16;
        for (int i = 0; i < 3; i++) {
            send(1, Buttons.RIGHT);
            ticks(1);
        }
        assertTrue(d.respawning());
        assertEquals(10 - ArenaSim.FALL_PENALTY, d.score);
        ticks(ArenaSim.RESPAWN_TICKS);
        assertFalse(d.respawning());
        assertFalse(ArenaSim.outside(d.x, d.y));
        assertEquals(10 - ArenaSim.FALL_PENALTY, d.score);
    }

    /**
     * Shover at 400, victim at 440 (40 px apart: no contact). The victim leaves just before the
     * dash. The dash puts the shover at 410: no contact with where the victim is now, but contact
     * with where the shover saw it, 3 ticks ago (RTT 0 + 3 ticks of interpolation delay).
     */
    @Test void shoveIsJudgedAgainstTheRewoundWorld() {
        start(2);
        toRunning();
        put(0, 400, 260);
        put(1, 440, 260);
        ticks(5);
        put(1, 440, 380); // the victim left after the shover's view was taken
        int before = ctx.ofType(MsgType.EVENT).size();
        send(0, Buttons.RIGHT | Buttons.ACTION);
        ticks(1);
        assertTrue(game.disc(0).dashing());
        List<FakeContext.Sent> events = ctx.ofType(MsgType.EVENT);
        assertEquals(before + 1, events.size());
        ByteBuffer ev = events.get(events.size() - 1).payload();
        assertEquals(HillCodec.EV_SHOVE, ev.get() & 0xFF);
        HillCodec.Shove s = HillCodec.readShove(ev);
        int expectedRewind = WorldHistory.rewindTicks(0, HillGame.INTERP_DELAY_TICKS);
        assertEquals(3, expectedRewind);
        assertEquals(new HillCodec.Shove(0, 1, expectedRewind, 440 << 16, 260 << 16), s);
        // pushed along +x from the shover's position, though the shover never touched it now
        assertEquals(ArenaSim.SHOVE_SPEED, game.disc(1).vx, 1);
        assertEquals(1, game.shoves);
        assertEquals(3, game.rewindMax);
        assertTrue(ctx.log.stream().anyMatch(l -> l.contains("rewind 3 ticks")));
        // one shove per victim per dash
        send(0, Buttons.RIGHT | Buttons.ACTION);
        ticks(1);
        assertEquals(1, game.shoves);
    }

    @Test void noShoveWhenTheVictimHadLeftBeforeTheShoverLooked() {
        start(2);
        toRunning();
        put(0, 400, 260);
        put(1, 440, 260);
        ticks(5);
        put(1, 440, 380);
        ticks(4); // more than the 3-tick rewind
        send(0, Buttons.RIGHT | Buttons.ACTION);
        ticks(1);
        assertTrue(game.disc(0).dashing());
        assertEquals(0, game.shoves);
        assertEquals(0, game.disc(1).vx);
        assertTrue(ctx.ofType(MsgType.EVENT).isEmpty());
    }

    @Test void presentContactStillCollides() {
        start(2);
        toRunning();
        put(0, 470, 300);
        put(1, 490, 300);
        ticks(1);
        assertFalse(ArenaSim.overlaps(game.disc(0).x, game.disc(0).y, game.disc(1).x, game.disc(1).y));
    }

    @Test void completesWithTiedPlacements() {
        start(4);
        toRunning();
        put(0, 480, 260);
        int max = game.maxDurationTicks();
        int t = COUNTDOWN + 1;
        while (!game.isComplete() && t < max) {
            ticks(1);
            t++;
        }
        assertTrue(game.isComplete());
        assertEquals(HillCodec.PHASE_DONE, game.phase());
        assertEquals(ArenaSim.ROUND_TICKS - 1, game.disc(0).score);
        assertEquals(Map.of(0, 1, 1, 2, 2, 2, 3, 2), game.placements());
        assertTrue(ctx.log.stream().anyMatch(l -> l.contains("round over")));
    }

    @Test void snapshotIsPerViewerAndDecodes() {
        start(4);
        toRunning();
        game.disc(2).score = 77;
        ByteBuffer out = ByteBuffer.allocate(256);
        out.put((byte) MinigameId.KING_OF_THE_HILL.code);
        out.putInt(ctx.tick);
        game.writeSnapshotFor(1, ctx.tick, out);
        assertEquals(1 + 4 + 4 + 7 + 23 + 1 + 3 * 12, out.position());
        out.flip();
        out.get();
        HillCodec.Snapshot s = HillCodec.read(out);
        assertEquals(ctx.tick, s.serverTick());
        assertTrue(game.disc(1).sameMotion(s.own()));
        assertNull(s.remotes()[1]);
        assertEquals(77, s.remotes()[2].score());
    }

    @Test void invalidMessagesAreIgnored() {
        start(2);
        game.onMessage(0, MsgType.TURN_ACTION, ByteBuffer.allocate(4));
        game.onMessage(3, MsgType.INPUT_CMD, ByteBuffer.wrap(new byte[] {1, 0, 0, 1}));
        game.onMessage(0, MsgType.INPUT_CMD, ByteBuffer.wrap(new byte[] {9}));
        game.onMessage(0, MsgType.INPUT_CMD, ByteBuffer.wrap(new byte[] {2, 0}));
        assertEquals(4, game.invalid);
        ticks(1);
    }

    @Test void disconnectedPlayerIdles() {
        start(2);
        toRunning();
        ctx.disconnected.add(1);
        int x = game.disc(1).x;
        for (int i = 0; i < 10; i++) {
            send(1, Buttons.LEFT);
            ticks(1);
        }
        assertEquals(x, game.disc(1).x);
        game.onConnectionChanged(1, true);
    }

    @Test void rewindFormula() {
        assertEquals(3, WorldHistory.rewindTicks(0, 3));
        assertEquals(6, WorldHistory.rewindTicks(100_000, 3));
        assertEquals(15, WorldHistory.rewindTicks(2_000_000, 3));
        assertEquals(0, WorldHistory.rewindTicks(-5, 0));
    }
}
