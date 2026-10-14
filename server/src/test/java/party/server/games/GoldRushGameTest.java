package party.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import party.common.game.PlayerInfo;
import party.common.game.goldrush.GoldRushCodec;
import party.common.game.goldrush.GoldRushRules;
import party.common.net.MsgType;
import static org.junit.jupiter.api.Assertions.*;

class GoldRushGameTest {
    private FakeContext ctx;
    private GoldRushGame game;

    private void start(int players) {
        ctx = new FakeContext("--seed=5");
        game = new GoldRushGame();
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < players; i++) seats.add(new PlayerInfo(i, "P" + i, 0, i, false, true));
        game.onStart(ctx, seats, 0);
        tick();
    }

    private void tick() {
        game.tick(++ctx.tick);
    }

    private void pick(int p, int tile) {
        ByteBuffer b = ByteBuffer.allocate(4);
        GoldRushCodec.encodeAction(b, new GoldRushCodec.Action(game.phase(), tile));
        b.flip();
        game.onMessage(p, MsgType.TURN_ACTION, b);
    }

    private void untilPrompt(int phase) {
        for (int i = 0; i < 500; i++) {
            FakeContext.Sent last = ctx.last(MsgType.TURN_PROMPT);
            if (last != null && GoldRushCodec.decodePrompt(last.payload()).phase() == phase) return;
            tick();
        }
        fail("no prompt for phase " + phase);
    }

    private void finish() {
        for (int i = 0; i < 2000 && !game.isComplete(); i++) tick();
        assertTrue(game.isComplete());
    }

    @Test void digResultsGoOnlyToTheDigger() {
        start(3);
        pick(0, 0);
        pick(1, 4);
        pick(2, 4);
        tick();
        List<FakeContext.Sent> results = ctx.ofType(MsgType.PRIVATE_EVENT);
        assertEquals(3, results.size());
        for (FakeContext.Sent s : results) {
            assertNotEquals(FakeContext.BROADCAST, s.to());
            ByteBuffer b = s.payload();
            assertEquals(GoldRushCodec.EV_DIG_RESULT, b.get());
            GoldRushCodec.DigResult r = GoldRushCodec.decodeDigResult(b);
            int expectedTile = s.to() == 0 ? 0 : 4;
            assertEquals(expectedTile, r.tile(), "player " + s.to() + " only learns its own tile");
            assertEquals(game.values()[r.tile()], r.value());
            assertEquals(r.tile() == 4 ? 2 : 1, r.diggers());
        }
    }

    @Test void noValueOrTotalIsBroadcastBeforeShowdown() {
        start(4);
        for (int phase = 1; phase <= 3; phase++) {
            untilPrompt(phase);
            for (int p = 0; p < 4; p++) pick(p, (phase - 1) * 3 + p % 3);
            tick();
        }
        finish();
        for (FakeContext.Sent s : ctx.sent) {
            if (s.to() != FakeContext.BROADCAST) continue;
            ByteBuffer b = s.payload();
            if (s.type() == MsgType.TURN_PROMPT) continue; // phase, timeout, mask: no values
            int code = b.get();
            assertTrue(code == GoldRushCodec.EV_PICKED || code == GoldRushCodec.EV_PHASE_DUG || code == GoldRushCodec.EV_SHOWDOWN,
                    "unexpected broadcast event " + code);
            if (code == GoldRushCodec.EV_PICKED) assertEquals(2, b.remaining(), "PICKED is phase + player only");
            if (code == GoldRushCodec.EV_PHASE_DUG) {
                GoldRushCodec.PhaseDug d = GoldRushCodec.decodePhaseDug(b);
                assertFalse(b.hasRemaining(), "PHASE_DUG carries (player, tile) pairs and nothing else");
                assertFalse(d.digs().isEmpty());
            }
        }
        long showdowns = ctx.sent.stream().filter(s -> s.to() == FakeContext.BROADCAST && s.payload().get() == GoldRushCodec.EV_SHOWDOWN).count();
        assertEquals(1, showdowns);
    }

    @Test void totalsAreTheSumOfSharesAndPlacementsHandleTies() {
        start(2);
        int[] expected = new int[2];
        for (int phase = 1; phase <= 3; phase++) {
            untilPrompt(phase);
            // both dig the same tile: equal shares, so the game must end in a tie
            int tile = phase - 1;
            pick(0, tile);
            pick(1, tile);
            tick();
            int share = GoldRushRules.share(game.values()[tile], 2);
            expected[0] += share;
            expected[1] += share;
        }
        finish();
        assertEquals(expected[0], game.total(0));
        assertEquals(expected[1], game.total(1));
        assertEquals(Map.of(0, 1, 1, 1), game.placements());
        ByteBuffer b = ctx.last(MsgType.EVENT).payload();
        assertEquals(GoldRushCodec.EV_SHOWDOWN, b.get());
        GoldRushCodec.Showdown s = GoldRushCodec.decodeShowdown(b);
        assertEquals(expected[0], s.totals().get(0).total());
    }

    @Test void timeoutResolvesMissingPicks() {
        start(3);
        pick(0, 2);
        for (int i = 0; i < GoldRushRules.PICK_TIMEOUT_TICKS + 1; i++) tick();
        assertEquals(1, ctx.ofType(MsgType.PRIVATE_EVENT).size(), "only the player who picked digs");
        assertNotNull(ctx.ofType(MsgType.EVENT).stream().filter(s -> s.payload().get() == GoldRushCodec.EV_PHASE_DUG).findFirst().orElse(null));
    }

    @Test void invalidPicksAreIgnored() {
        start(2);
        pick(0, 9);
        pick(0, 3);
        pick(0, 4); // already picked this phase
        assertEquals(1, ctx.ofType(MsgType.EVENT).size());
        tick();
        pick(1, 3);
        tick();
        untilPrompt(2);
        pick(1, 3); // dug in phase 1
        assertTrue(ctx.log.stream().anyMatch(l -> l.startsWith("invalid pick")));
    }

    @Test void reconnectGetsOwnResultsOnly() {
        start(2);
        pick(0, 0);
        pick(1, 1);
        tick();
        game.onConnectionChanged(1, true);
        FakeContext.Sent s = ctx.last(MsgType.PRIVATE_EVENT);
        assertEquals(1, s.to());
        ByteBuffer b = s.payload();
        assertEquals(GoldRushCodec.EV_STATE_SYNC, b.get());
        GoldRushCodec.StateSync sync = GoldRushCodec.decodeStateSync(b);
        assertEquals(1, sync.myResults().size());
        assertEquals(1, sync.myResults().get(0).tile());
        assertEquals(1, sync.dugByMask()[0]);
        assertEquals(2, sync.dugByMask()[1]);
    }
}
