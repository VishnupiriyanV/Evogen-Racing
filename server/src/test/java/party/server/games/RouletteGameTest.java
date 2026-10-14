package party.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import party.common.game.PlayerInfo;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;
import party.common.game.roulette.RouletteRules;
import party.common.net.MsgType;
import static org.junit.jupiter.api.Assertions.*;

class RouletteGameTest {
    private static final int COUNTDOWN = 30;
    private static final int GUARD = 5000;

    private FakeContext ctx;
    private RouletteGame game;
    private int players;
    private int noncesSentFor;

    private void start(int n, String... args) {
        players = n;
        ctx = new FakeContext(args);
        game = new RouletteGame();
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < n; i++) seats.add(new PlayerInfo(i, "P" + i, 0, i, false, true));
        game.onStart(ctx, seats, COUNTDOWN);
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) {
            sendNoncesOnce();
            game.tick(++ctx.tick);
        }
    }

    private void sendNoncesOnce() {
        if (noncesSentFor == game.loadNo()) return;
        noncesSentFor = game.loadNo();
        for (int p = 0; p < players; p++) {
            ByteBuffer b = ByteBuffer.allocate(32);
            byte[] nonce = new byte[16];
            nonce[0] = (byte) (p + 1);
            RouletteCodec.encodeNonce(b, new RouletteCodec.Nonce(game.loadNo(), nonce));
            b.flip();
            game.onMessage(p, MsgType.NONCE, b);
        }
    }

    /** Ticks until the next TURN_PROMPT (or completion); returns it or null. */
    private RouletteCodec.TurnPrompt awaitPrompt() {
        int prompts = ctx.ofType(MsgType.TURN_PROMPT).size();
        for (int i = 0; i < GUARD && !game.isComplete(); i++) {
            if (ctx.ofType(MsgType.TURN_PROMPT).size() > prompts) {
                return RouletteCodec.decodeTurnPrompt(ctx.last(MsgType.TURN_PROMPT).payload());
            }
            ticks(1);
        }
        return null;
    }

    private void act(int p, int step, int action, int item, int target) {
        ByteBuffer b = ByteBuffer.allocate(8);
        RouletteCodec.encodeTurnAction(b, new RouletteCodec.TurnAction(step, action, item, target));
        b.flip();
        game.onMessage(p, MsgType.TURN_ACTION, b);
    }

    private void shoot(RouletteCodec.TurnPrompt pr, int target) {
        act(pr.actorId(), pr.step(), RouletteCodec.ACTION_SHOOT, 0, target);
    }

    private void use(RouletteCodec.TurnPrompt pr, int item, int target) {
        act(pr.actorId(), pr.step(), RouletteCodec.ACTION_ITEM, item, target);
    }

    private int firstOpponent(int p) {
        for (int i = 1; i < players; i++) {
            int o = (p + i) % players;
            if (game.alive().contains(o)) return o;
        }
        return -1;
    }

    private boolean currentLive() {
        return game.shells()[game.shellIndex()];
    }

    private List<FakeContext.Sent> broadcasts() {
        return ctx.sent.stream().filter(s -> s.to() == FakeContext.BROADCAST).toList();
    }

    private void playOut() {
        for (int guard = 0; guard < 500 && !game.isComplete(); guard++) {
            RouletteCodec.TurnPrompt pr = awaitPrompt();
            if (pr == null) break;
            shoot(pr, firstOpponent(pr.actorId()));
        }
        ticks(RouletteGame.AFTER_GAME_OVER_TICKS + 1);
    }

    @Test void fourPlayersPlayToCompletion() {
        start(4);
        playOut();
        assertTrue(game.isComplete());
        assertEquals(1, game.alive().size());
        Map<Integer, Integer> pl = game.placements();
        assertEquals(List.of(1, 2, 3, 4), pl.values().stream().sorted().toList());
        assertEquals(1, pl.get(game.alive().get(0)));
        assertEquals(1, ctx.ofType(MsgType.EVENT).stream()
                .filter(s -> s.payload().get() == RouletteCodec.EV_GAME_OVER).count());
        // every load was revealed, and every reveal opens its commitment
        List<FakeContext.Sent> commits = ctx.ofType(MsgType.COMMIT), reveals = ctx.ofType(MsgType.REVEAL);
        assertEquals(commits.size(), reveals.size());
        for (int i = 0; i < reveals.size(); i++) {
            RouletteCodec.Commit c = RouletteCodec.decodeCommit(commits.get(i).payload());
            RouletteCodec.Reveal r = RouletteCodec.decodeReveal(reveals.get(i).payload());
            assertEquals(c.loadNo(), r.loadNo());
            assertTrue(RouletteRng.verifyCommit(c.commit(), r.seed()));
            assertEquals(1, r.nonceBySeat()[0][0], "seat 0's nonce is the one it sent");
        }
    }

    @Test void stepsAreUniqueAndIncreasing() {
        start(2);
        playOut();
        int last = 0;
        for (FakeContext.Sent s : broadcasts()) {
            ByteBuffer b = s.payload();
            int step;
            if (s.type() == MsgType.TURN_PROMPT) step = b.getShort() & 0xFFFF;
            else if (s.type() == MsgType.EVENT) {
                b.get();
                step = b.getShort() & 0xFFFF;
            } else continue;
            assertEquals(last + 1, step);
            last = step;
        }
    }

    /** What the broadcasts tell about the shells is exactly what has been fired or ejected so far. */
    @Test void noBroadcastLeaksTheOrderBeforeTheReveal() {
        start(3);
        game.giveItem(0, RouletteRules.ITEM_MAGNIFIER);
        game.giveItem(1, RouletteRules.ITEM_EJECTOR);
        game.giveItem(2, RouletteRules.ITEM_MAGNIFIER);
        for (int guard = 0; guard < 500 && !game.isComplete(); guard++) {
            RouletteCodec.TurnPrompt pr = awaitPrompt();
            if (pr == null) break;
            int p = pr.actorId();
            if (game.items(p).contains(RouletteRules.ITEM_MAGNIFIER)) use(pr, RouletteRules.ITEM_MAGNIFIER, 255);
            else if (game.items(p).contains(RouletteRules.ITEM_EJECTOR)) use(pr, RouletteRules.ITEM_EJECTOR, 255);
            else shoot(pr, firstOpponent(p));
        }
        ticks(RouletteGame.AFTER_GAME_OVER_TICKS + 1);
        assertTrue(game.isComplete());

        int live = 0, blank = 0, consumed = 0, liveSeen = 0, blankSeen = 0, load = 0;
        for (FakeContext.Sent s : broadcasts()) {
            ByteBuffer b = s.payload();
            assertNotEquals(MsgType.PRIVATE_EVENT, s.type());
            if (s.type() == MsgType.TURN_PROMPT) {
                RouletteCodec.Table t = RouletteCodec.decodeTurnPrompt(b).table();
                assertEquals(load, t.loadNo());
                assertEquals(consumed, t.shellIndex());
                assertEquals(live - liveSeen, t.liveLeft());
                assertEquals(blank - blankSeen, t.blankLeft());
            } else if (s.type() == MsgType.EVENT) {
                int code = b.get() & 0xFF;
                if (code == RouletteCodec.EV_LOAD) {
                    RouletteCodec.Load l = RouletteCodec.decodeLoad(b);
                    load = l.loadNo();
                    live = l.live();
                    blank = l.blank();
                    consumed = liveSeen = blankSeen = 0;
                } else if (code == RouletteCodec.EV_SHOT) {
                    RouletteCodec.Shot shot = RouletteCodec.decodeShot(b);
                    assertEquals(consumed, shot.shellIndex(), "only the next shell is ever shown");
                    consumed++;
                    if (shot.live()) liveSeen++; else blankSeen++;
                } else if (code == RouletteCodec.EV_ITEM_USED) {
                    RouletteCodec.ItemUsed u = RouletteCodec.decodeItemUsed(b);
                    assertEquals(consumed, u.shellIndex());
                    if (u.item() == RouletteRules.ITEM_MAGNIFIER) assertEquals(0, u.result(), "the peek is not public");
                    if (u.item() == RouletteRules.ITEM_EJECTOR) {
                        consumed++;
                        if (u.result() == 1) liveSeen++; else blankSeen++;
                    }
                }
            }
        }
    }

    @Test void magnifierResultGoesOnlyToTheUser() {
        start(3);
        RouletteCodec.TurnPrompt pr = awaitPrompt();
        int p = pr.actorId();
        game.items(p).clear(); // the deal may have given one already
        game.giveItem(p, RouletteRules.ITEM_MAGNIFIER);
        int privates = ctx.ofType(MsgType.PRIVATE_EVENT).size();
        use(pr, RouletteRules.ITEM_MAGNIFIER, 255);
        List<FakeContext.Sent> priv = ctx.ofType(MsgType.PRIVATE_EVENT);
        assertEquals(privates + 1, priv.size());
        FakeContext.Sent s = priv.get(priv.size() - 1);
        assertEquals(p, s.to());
        ByteBuffer b = s.payload();
        assertEquals(RouletteCodec.EV_PEEK, b.get() & 0xFF);
        RouletteCodec.Peek peek = RouletteCodec.decodePeek(b);
        assertEquals(game.shellIndex(), peek.shellIndex());
        assertEquals(currentLive(), peek.live());
        assertEquals(game.loadNo(), peek.loadNo());
        assertFalse(game.items(p).contains(RouletteRules.ITEM_MAGNIFIER), "the glass is used up");
        // the same turn continues with a fresh prompt
        RouletteCodec.TurnPrompt again = awaitPrompt();
        assertEquals(p, again.actorId());
    }

    @Test void invalidActionsAreIgnored() {
        start(3);
        RouletteCodec.TurnPrompt pr = awaitPrompt();
        int p = pr.actorId(), other = firstOpponent(p);
        int sent = ctx.sent.size();
        act(other, pr.step(), RouletteCodec.ACTION_SHOOT, 0, p);                       // not your turn
        act(p, pr.step() - 1, RouletteCodec.ACTION_SHOOT, 0, other);                   // stale prompt
        act(p, pr.step(), RouletteCodec.ACTION_SHOOT, 0, 99);                          // nobody there
        act(p, pr.step(), 7, 0, other);                                                // unknown action
        game.items(p).clear();
        act(p, pr.step(), RouletteCodec.ACTION_ITEM, RouletteRules.ITEM_SAW, 255);     // not held
        act(p, pr.step(), RouletteCodec.ACTION_ITEM, 42, 255);                         // not an item
        game.giveItem(p, RouletteRules.ITEM_CUFFS);
        act(p, pr.step(), RouletteCodec.ACTION_ITEM, RouletteRules.ITEM_CUFFS, p);     // cuff yourself
        game.onMessage(p, MsgType.TURN_ACTION, ByteBuffer.wrap(new byte[] {1}));       // short
        assertEquals(sent, ctx.sent.size(), "nothing was sent");
        assertEquals(p, game.actor());
        assertTrue(ctx.log.stream().filter(l -> l.startsWith("invalid action")).count() >= 7);
        assertTrue(ctx.log.contains("short message from " + p));
    }

    @Test void cigarettesHealUpToTheMaximum() {
        start(2);
        RouletteCodec.TurnPrompt pr = awaitPrompt();
        int p = pr.actorId();
        game.giveItem(p, RouletteRules.ITEM_MEDKIT);
        game.giveItem(p, RouletteRules.ITEM_MEDKIT);
        use(pr, RouletteRules.ITEM_MEDKIT, 255);
        assertEquals(RouletteRules.MAX_HEALTH, game.health(p));
        pr = awaitPrompt();
        int events = ctx.ofType(MsgType.EVENT).size();
        use(pr, RouletteRules.ITEM_MEDKIT, 255);
        assertEquals(events, ctx.ofType(MsgType.EVENT).size(), "health is already full");
    }

    @Test void blankAtYourselfKeepsTheTurn() {
        start(2);
        RouletteCodec.TurnPrompt pr = awaitPrompt();
        for (int guard = 0; guard < 100; guard++) {
            assertNotNull(pr);
            int p = pr.actorId();
            boolean live = currentLive();
            shoot(pr, live ? firstOpponent(p) : p);
            RouletteCodec.TurnPrompt next = awaitPrompt();
            if (!live) {
                assertEquals(p, next.actorId(), "a blank at yourself keeps the turn");
                return;
            }
            assertNotEquals(p, next.actorId(), "a live shot passes the turn");
            pr = next;
        }
        fail("never saw a blank");
    }

    @Test void handcuffsSkipTheirNextTurn() {
        start(3);
        RouletteCodec.TurnPrompt pr = awaitPrompt();
        int a = pr.actorId(), b = (a + 1) % 3, c = (a + 2) % 3;
        game.giveItem(a, RouletteRules.ITEM_CUFFS);
        game.giveItem(a, RouletteRules.ITEM_CUFFS);
        use(pr, RouletteRules.ITEM_CUFFS, b);
        pr = awaitPrompt();
        assertTrue(pr.cuffsUsed());
        assertTrue(pr.table().seats().get(b).cuffed());
        int events = ctx.ofType(MsgType.EVENT).size();
        use(pr, RouletteRules.ITEM_CUFFS, c);
        assertEquals(events, ctx.ofType(MsgType.EVENT).size(), "one pair of cuffs per turn");
        shoot(pr, c);
        RouletteCodec.TurnPrompt next = awaitPrompt();
        assertEquals(c, next.actorId(), "b was skipped");
        assertFalse(next.table().seats().get(b).cuffed(), "and is free again");
        assertTrue(ctx.ofType(MsgType.EVENT).stream().anyMatch(s -> {
            ByteBuffer body = s.payload();
            return (body.get() & 0xFF) == RouletteCodec.EV_SKIPPED && RouletteCodec.decodeSkipped(body).playerId() == b;
        }));
    }

    @Test void sawDoublesTheDamage() {
        start(2);
        for (int guard = 0; guard < 100; guard++) {
            RouletteCodec.TurnPrompt pr = awaitPrompt();
            assertNotNull(pr);
            int p = pr.actorId(), o = firstOpponent(p);
            if (currentLive()) {
                game.giveItem(p, RouletteRules.ITEM_SAW);
                use(pr, RouletteRules.ITEM_SAW, 255);
                pr = awaitPrompt();
                assertTrue(pr.table().sawActive());
                int before = game.health(o);
                shoot(pr, o);
                assertEquals(before - 2, game.health(o));
                RouletteCodec.Shot shot = lastShot();
                assertEquals(2, shot.damage());
                assertEquals(before - 2, shot.healthAfter());
                return;
            }
            shoot(pr, p); // a blank at yourself: same player again
        }
        fail("never saw a live shell");
    }

    private RouletteCodec.Shot lastShot() {
        List<FakeContext.Sent> ev = ctx.ofType(MsgType.EVENT);
        for (int i = ev.size() - 1; i >= 0; i--) {
            ByteBuffer b = ev.get(i).payload();
            if ((b.get() & 0xFF) == RouletteCodec.EV_SHOT) return RouletteCodec.decodeShot(b);
        }
        return null;
    }

    @Test void beerEjectsAndRevealsTheShell() {
        start(2);
        RouletteCodec.TurnPrompt pr = awaitPrompt();
        boolean live = currentLive();
        int index = game.shellIndex();
        game.giveItem(pr.actorId(), RouletteRules.ITEM_EJECTOR);
        use(pr, RouletteRules.ITEM_EJECTOR, 255);
        List<FakeContext.Sent> ev = ctx.ofType(MsgType.EVENT);
        ByteBuffer b = ev.get(ev.size() - 1).payload();
        assertEquals(RouletteCodec.EV_ITEM_USED, b.get() & 0xFF);
        RouletteCodec.ItemUsed u = RouletteCodec.decodeItemUsed(b);
        assertEquals(index, u.shellIndex());
        assertEquals(live ? 1 : 0, u.result());
    }

    @Test void tamperFlagChangesTheRevealedSeed() {
        for (boolean tamper : new boolean[] {false, true}) {
            if (tamper) start(2, "--tamper-roulette");
            else start(2);
            byte[] commit = RouletteCodec.decodeCommit(ctx.last(MsgType.COMMIT).payload()).commit();
            for (int guard = 0; guard < 100 && ctx.ofType(MsgType.REVEAL).isEmpty(); guard++) {
                RouletteCodec.TurnPrompt pr = awaitPrompt();
                shoot(pr, pr.actorId() == 0 ? 1 : 0);
            }
            RouletteCodec.Reveal r = RouletteCodec.decodeReveal(ctx.ofType(MsgType.REVEAL).get(0).payload());
            assertEquals(!tamper, RouletteRng.verifyCommit(commit, r.seed()));
        }
    }

    @Test void timeoutMakesTheServerShoot() {
        start(2);
        RouletteCodec.TurnPrompt pr = awaitPrompt();
        assertEquals(RouletteGame.TURN_TIMEOUT_TICKS, pr.timeoutTicks());
        int events = ctx.ofType(MsgType.EVENT).size();
        ticks(RouletteGame.TURN_TIMEOUT_TICKS + 1);
        assertTrue(ctx.ofType(MsgType.EVENT).size() > events, "server shot for the idle player");
        assertTrue(ctx.log.stream().anyMatch(l -> l.startsWith("turn timeout")));
    }

    @Test void timeoutShootsYourselfOnlyWhenYouKnowItIsBlank() {
        start(2);
        for (int guard = 0; guard < 100; guard++) {
            RouletteCodec.TurnPrompt pr = awaitPrompt();
            int p = pr.actorId();
            if (!currentLive()) {
                game.giveItem(p, RouletteRules.ITEM_MAGNIFIER);
                use(pr, RouletteRules.ITEM_MAGNIFIER, 255);
                awaitPrompt();
                ticks(RouletteGame.TURN_TIMEOUT_TICKS + RouletteGame.AFTER_ITEM_TICKS + 1);
                RouletteCodec.Shot s = lastShot();
                assertEquals(p, s.shooterId());
                assertEquals(p, s.targetId());
                return;
            }
            shoot(pr, firstOpponent(p));
        }
        fail("never saw a blank");
    }

    @Test void disconnectedPlayerActsAfterThreeSeconds() {
        start(2);
        RouletteCodec.TurnPrompt pr = awaitPrompt();
        ctx.disconnected.add(pr.actorId());
        int events = ctx.ofType(MsgType.EVENT).size();
        ticks(RouletteGame.DISCONNECTED_TURN_TICKS + 1);
        assertTrue(ctx.ofType(MsgType.EVENT).size() > events);
    }

    @Test void reconnectGetsPrivateStateSyncWithOnlyItsOwnPeeks() {
        start(3);
        RouletteCodec.TurnPrompt pr = awaitPrompt();
        int p = pr.actorId(), other = firstOpponent(p);
        game.giveItem(p, RouletteRules.ITEM_MAGNIFIER);
        use(pr, RouletteRules.ITEM_MAGNIFIER, 255);
        awaitPrompt();

        game.onConnectionChanged(other, true);
        RouletteCodec.StateSync theirs = sync(other);
        assertTrue(theirs.peeks().isEmpty(), "someone else's peek is not shared");
        assertEquals(p, theirs.actorId());
        assertEquals(3, theirs.table().seats().size());
        assertEquals(game.loadNo(), theirs.table().loadNo());

        game.onConnectionChanged(p, true);
        RouletteCodec.StateSync mine = sync(p);
        assertEquals(List.of(new RouletteCodec.Shell(game.shellIndex(), currentLive())), mine.peeks());
        assertArrayEquals(RouletteCodec.decodeCommit(ctx.last(MsgType.COMMIT).payload()).commit(), mine.commit());
    }

    private RouletteCodec.StateSync sync(int to) {
        FakeContext.Sent s = ctx.last(MsgType.PRIVATE_EVENT);
        assertEquals(to, s.to());
        ByteBuffer b = s.payload();
        assertEquals(RouletteCodec.EV_STATE_SYNC, b.get() & 0xFF);
        return RouletteCodec.decodeStateSync(b);
    }

    @Test void forceEndRanksTheLivingByHealth() {
        start(4);
        assertEquals(Map.of(0, 1, 1, 1, 2, 1, 3, 1), game.placements());
        // damage someone: they drop below the others
        for (int guard = 0; guard < 100; guard++) {
            RouletteCodec.TurnPrompt pr = awaitPrompt();
            int p = pr.actorId(), o = firstOpponent(p);
            boolean live = currentLive();
            shoot(pr, o);
            if (live) {
                Map<Integer, Integer> pl = game.placements();
                Map<Integer, Integer> expect = new HashMap<>();
                for (int i = 0; i < 4; i++) expect.put(i, i == o ? 4 : 1);
                assertEquals(expect, pl);
                return;
            }
        }
        fail("never saw a live shell");
    }
}
