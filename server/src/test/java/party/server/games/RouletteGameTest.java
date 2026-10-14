package party.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import party.common.game.PlayerInfo;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;
import party.common.net.MsgType;
import static org.junit.jupiter.api.Assertions.*;

class RouletteGameTest {
    private static final int COUNTDOWN = 30;

    private FakeContext ctx;
    private RouletteGame game;

    private void start(int players, String... args) {
        ctx = new FakeContext(args);
        game = new RouletteGame();
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < players; i++) seats.add(new PlayerInfo(i, "P" + i, 0, i, false, true));
        game.onStart(ctx, seats, COUNTDOWN);
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) game.tick(++ctx.tick);
    }

    private void sendNonces(int players) {
        for (int p = 0; p < players; p++) {
            ByteBuffer b = ByteBuffer.allocate(32);
            byte[] nonce = new byte[16];
            nonce[0] = (byte) (p + 1);
            RouletteCodec.encodeNonce(b, new RouletteCodec.Nonce(game.cylinderNo(), nonce));
            b.flip();
            game.onMessage(p, MsgType.NONCE, b);
        }
    }

    private void action(int p, int action) {
        ByteBuffer b = ByteBuffer.allocate(4);
        RouletteCodec.encodeTurnAction(b, action);
        b.flip();
        game.onMessage(p, MsgType.TURN_ACTION, b);
    }

    /** Waits for the next prompt (or completion), returns the actor or -1. */
    private int awaitPrompt() {
        int prompts = ctx.ofType(MsgType.TURN_PROMPT).size();
        for (int i = 0; i < 2000 && !game.isComplete(); i++) {
            if (ctx.ofType(MsgType.TURN_PROMPT).size() > prompts) {
                return RouletteCodec.decodeTurnPrompt(ctx.last(MsgType.TURN_PROMPT).payload()).actorId();
            }
            if (ctx.ofType(MsgType.COMMIT).size() > game.cylinderNo() - 1 && game.actor() == RouletteCodec.NO_ACTOR) sendNoncesOnce();
            ticks(1);
        }
        return -1;
    }

    private int noncesSentFor;

    private void sendNoncesOnce() {
        if (noncesSentFor == game.cylinderNo()) return;
        noncesSentFor = game.cylinderNo();
        sendNonces(4);
    }

    @Test void fourPlayersPlayToCompletion() {
        start(4);
        int bangs = 0;
        for (int guard = 0; guard < 200 && !game.isComplete(); guard++) {
            int actor = awaitPrompt();
            if (actor < 0) break;
            int before = game.alive().size();
            action(actor, RouletteCodec.ACTION_PULL);
            if (game.alive().size() < before) bangs++;
        }
        ticks(RouletteGame.AFTER_BANG_TICKS + 1);
        assertTrue(game.isComplete());
        assertEquals(3, bangs, "exactly one elimination per cylinder");
        assertEquals(3, ctx.ofType(MsgType.REVEAL).size());
        Map<Integer, Integer> pl = game.placements();
        assertEquals(4, pl.size());
        assertEquals(List.of(1, 2, 3, 4), pl.values().stream().sorted().toList());
        assertEquals(1, pl.get(game.alive().get(0)));
    }

    @Test void revealMatchesCommitAndPulls() {
        start(2);
        int actor = awaitPrompt();
        byte[] commit = RouletteCodec.decodeCommit(ctx.last(MsgType.COMMIT).payload()).commit();
        while (!game.isComplete() && ctx.ofType(MsgType.REVEAL).isEmpty()) {
            action(actor, RouletteCodec.ACTION_PULL);
            if (!ctx.ofType(MsgType.REVEAL).isEmpty()) break;
            actor = awaitPrompt();
        }
        RouletteCodec.Reveal r = RouletteCodec.decodeReveal(ctx.last(MsgType.REVEAL).payload());
        assertTrue(RouletteRng.verifyCommit(commit, r.seed()));
        assertEquals(1, r.nonceBySeat()[0][0], "seat 0's nonce is the one it sent");
    }

    @Test void actionFromTheWrongPlayerIsIgnored() {
        start(3);
        int actor = awaitPrompt();
        int other = (actor + 1) % 3;
        int events = ctx.ofType(MsgType.EVENT).size();
        action(other, RouletteCodec.ACTION_PULL);
        assertEquals(events, ctx.ofType(MsgType.EVENT).size());
        assertTrue(ctx.log.stream().anyMatch(l -> l.startsWith("invalid action")));
        assertEquals(actor, game.actor());
    }

    @Test void secondSpinIsRejected() {
        start(2);
        int actor = awaitPrompt();
        action(actor, RouletteCodec.ACTION_SPIN_AND_PULL);
        // play on until the same player acts again, then try to spin twice
        for (int guard = 0; guard < 50 && !game.isComplete(); guard++) {
            int next = awaitPrompt();
            if (next < 0) break;
            if (next == actor) {
                int events = ctx.ofType(MsgType.EVENT).size();
                action(actor, RouletteCodec.ACTION_SPIN_AND_PULL);
                assertEquals(events, ctx.ofType(MsgType.EVENT).size(), "no spins left");
                return;
            }
            action(next, RouletteCodec.ACTION_PULL);
        }
    }

    @Test void timeoutAutoPulls() {
        start(2);
        awaitPrompt();
        int results = ctx.ofType(MsgType.EVENT).size();
        ticks(RouletteGame.TURN_TIMEOUT_TICKS + 1);
        assertTrue(ctx.ofType(MsgType.EVENT).size() > results, "server pulled for the idle player");
    }

    @Test void disconnectedPlayerAutoPullsAfterTwoSeconds() {
        start(2);
        int actor = awaitPrompt();
        ctx.disconnected.add(actor);
        int results = ctx.ofType(MsgType.EVENT).size();
        ticks(RouletteGame.DISCONNECTED_TURN_TICKS + 1);
        assertTrue(ctx.ofType(MsgType.EVENT).size() > results);
    }

    @Test void tamperFlagChangesTheRevealedSeed() {
        start(2, "--tamper-roulette");
        int actor = awaitPrompt();
        byte[] commit = RouletteCodec.decodeCommit(ctx.last(MsgType.COMMIT).payload()).commit();
        while (ctx.ofType(MsgType.REVEAL).isEmpty()) {
            action(actor, RouletteCodec.ACTION_PULL);
            if (!ctx.ofType(MsgType.REVEAL).isEmpty()) break;
            actor = awaitPrompt();
        }
        RouletteCodec.Reveal r = RouletteCodec.decodeReveal(ctx.last(MsgType.REVEAL).payload());
        assertFalse(RouletteRng.verifyCommit(commit, r.seed()));
    }

    @Test void reconnectGetsPrivateStateSync() {
        start(3);
        awaitPrompt();
        game.onConnectionChanged(1, true);
        FakeContext.Sent s = ctx.last(MsgType.PRIVATE_EVENT);
        assertEquals(1, s.to());
        ByteBuffer b = s.payload();
        assertEquals(RouletteCodec.EV_STATE_SYNC, b.get() & 0xFF);
        RouletteCodec.StateSync sync = RouletteCodec.decodeStateSync(b);
        assertEquals(game.cylinderNo(), sync.cylinderNo());
        assertEquals(3, sync.aliveIds().size());
        assertEquals(game.actor(), sync.actorId());
    }

    @Test void forceEndSharesFirstAmongTheAlive() {
        start(4);
        Map<Integer, Integer> pl = game.placements();
        assertEquals(Map.of(0, 1, 1, 1, 2, 1, 3, 1), pl);
    }
}
