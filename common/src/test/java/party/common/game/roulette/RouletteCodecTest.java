package party.common.game.roulette;

import java.nio.ByteBuffer;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RouletteCodecTest {
    private final ByteBuffer b = ByteBuffer.allocate(1186);

    private static byte[] filled(int n, int v) {
        byte[] a = new byte[n];
        for (int i = 0; i < n; i++) a[i] = (byte) (v + i);
        return a;
    }

    private ByteBuffer flipped() {
        b.flip();
        return b;
    }

    private static RouletteCodec.Table table() {
        return new RouletteCodec.Table(200, 3, 8, 2, 3, true, List.of(
                new RouletteCodec.SeatState(0, 4, false, List.of(1, 2, 3, 4, 5, 5)),
                new RouletteCodec.SeatState(201, 0, true, List.of()),
                new RouletteCodec.SeatState(7, 1, false, List.of(3))));
    }

    @Test void commitNonceReveal() {
        RouletteCodec.encodeCommit(b, new RouletteCodec.Commit(255, filled(32, 200)));
        RouletteCodec.encodeNonce(b, new RouletteCodec.Nonce(7, filled(16, 1)));
        byte[][] nonces = {filled(16, 0), filled(16, 50), filled(16, 100), filled(16, 150)};
        RouletteCodec.encodeReveal(b, new RouletteCodec.Reveal(9, filled(32, 128), nonces));
        ByteBuffer r = flipped();
        RouletteCodec.Commit c = RouletteCodec.decodeCommit(r);
        assertEquals(255, c.loadNo());
        assertArrayEquals(filled(32, 200), c.commit());
        RouletteCodec.Nonce n = RouletteCodec.decodeNonce(r);
        assertEquals(7, n.loadNo());
        assertArrayEquals(filled(16, 1), n.nonce());
        RouletteCodec.Reveal rv = RouletteCodec.decodeReveal(r);
        assertEquals(9, rv.loadNo());
        assertArrayEquals(filled(32, 128), rv.seed());
        for (int i = 0; i < 4; i++) assertArrayEquals(nonces[i], rv.nonceBySeat()[i]);
        assertFalse(r.hasRemaining());
    }

    @Test void promptAndAction() {
        RouletteCodec.TurnPrompt p = new RouletteCodec.TurnPrompt(65535, 201, 450, true, table());
        RouletteCodec.TurnAction a = new RouletteCodec.TurnAction(40000, RouletteCodec.ACTION_ITEM, RouletteRules.ITEM_CUFFS, 254);
        RouletteCodec.encodeTurnPrompt(b, p);
        RouletteCodec.encodeTurnAction(b, a);
        ByteBuffer r = flipped();
        assertEquals(p, RouletteCodec.decodeTurnPrompt(r));
        assertEquals(a, RouletteCodec.decodeTurnAction(r));
        assertFalse(r.hasRemaining());
    }

    @Test void publicEvents() {
        RouletteCodec.Load load = new RouletteCodec.Load(300, 2, 3, 5, List.of(
                new RouletteCodec.Dealt(0, List.of(1, 5)), new RouletteCodec.Dealt(3, List.of(2))));
        RouletteCodec.ItemUsed item = new RouletteCodec.ItemUsed(301, 2, 3, RouletteRules.ITEM_EJECTOR, RouletteCodec.NO_PLAYER, 7, 1);
        RouletteCodec.Shot shot = new RouletteCodec.Shot(302, 2, 3, 0, 4, true, 2, 0);
        RouletteCodec.Skipped skip = new RouletteCodec.Skipped(303, 200);
        RouletteCodec.GameOver over = new RouletteCodec.GameOver(304, 3);
        RouletteCodec.encodeLoad(b, load);
        RouletteCodec.encodeItemUsed(b, item);
        RouletteCodec.encodeShot(b, shot);
        RouletteCodec.encodeSkipped(b, skip);
        RouletteCodec.encodeGameOver(b, over);
        ByteBuffer r = flipped();
        assertEquals(RouletteCodec.EV_LOAD, r.get() & 0xFF);
        assertEquals(load, RouletteCodec.decodeLoad(r));
        assertEquals(RouletteCodec.EV_ITEM_USED, r.get() & 0xFF);
        assertEquals(item, RouletteCodec.decodeItemUsed(r));
        assertEquals(RouletteCodec.EV_SHOT, r.get() & 0xFF);
        assertEquals(shot, RouletteCodec.decodeShot(r));
        assertEquals(RouletteCodec.EV_SKIPPED, r.get() & 0xFF);
        assertEquals(skip, RouletteCodec.decodeSkipped(r));
        assertEquals(RouletteCodec.EV_GAME_OVER, r.get() & 0xFF);
        assertEquals(over, RouletteCodec.decodeGameOver(r));
        assertFalse(r.hasRemaining());
    }

    @Test void privateEvents() {
        RouletteCodec.Peek peek = new RouletteCodec.Peek(250, 6, true);
        RouletteCodec.StateSync sync = new RouletteCodec.StateSync(1234, 7, 89, false, filled(32, 9), 3, 4, table(),
                List.of(new RouletteCodec.Shell(0, false), new RouletteCodec.Shell(1, true)),
                List.of(new RouletteCodec.Shell(2, true)));
        RouletteCodec.encodePeek(b, peek);
        RouletteCodec.encodeStateSync(b, sync);
        ByteBuffer r = flipped();
        assertEquals(RouletteCodec.EV_PEEK, r.get() & 0xFF);
        assertEquals(peek, RouletteCodec.decodePeek(r));
        assertEquals(RouletteCodec.EV_STATE_SYNC, r.get() & 0xFF);
        RouletteCodec.StateSync s = RouletteCodec.decodeStateSync(r);
        assertArrayEquals(sync.commit(), s.commit());
        assertEquals(sync.step(), s.step());
        assertEquals(sync.actorId(), s.actorId());
        assertEquals(sync.timeoutTicksLeft(), s.timeoutTicksLeft());
        assertEquals(sync.liveTotal(), s.liveTotal());
        assertEquals(sync.blankTotal(), s.blankTotal());
        assertEquals(sync.table(), s.table());
        assertEquals(sync.revealed(), s.revealed());
        assertEquals(sync.peeks(), s.peeks());
        assertFalse(r.hasRemaining());
    }
}
