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

    @Test void commitAndNonce() {
        RouletteCodec.encodeCommit(b, new RouletteCodec.Commit(255, filled(32, 200)));
        RouletteCodec.encodeNonce(b, new RouletteCodec.Nonce(7, filled(16, 1)));
        ByteBuffer r = flipped();
        RouletteCodec.Commit c = RouletteCodec.decodeCommit(r);
        assertEquals(255, c.cylinderNo());
        assertArrayEquals(filled(32, 200), c.commit());
        RouletteCodec.Nonce n = RouletteCodec.decodeNonce(r);
        assertEquals(7, n.cylinderNo());
        assertArrayEquals(filled(16, 1), n.nonce());
        assertFalse(r.hasRemaining());
    }

    @Test void revealIsExactly97BytesAfterTheCylinder() {
        byte[][] nonces = {filled(16, 0), filled(16, 16), filled(16, 32), filled(16, 48)};
        RouletteCodec.encodeReveal(b, new RouletteCodec.Reveal(3, filled(32, 99), nonces));
        assertEquals(1 + 32 + 64, b.position());
        RouletteCodec.Reveal r = RouletteCodec.decodeReveal(flipped());
        assertEquals(3, r.cylinderNo());
        assertArrayEquals(filled(32, 99), r.seed());
        for (int s = 0; s < 4; s++) assertArrayEquals(nonces[s], r.nonceBySeat()[s]);
    }

    @Test void promptAndAction() {
        var p = new RouletteCodec.TurnPrompt(255, 3, 65535, 1, 5, 4);
        RouletteCodec.encodeTurnPrompt(b, p);
        RouletteCodec.encodeTurnAction(b, RouletteCodec.ACTION_SPIN_AND_PULL);
        ByteBuffer r = flipped();
        assertEquals(p, RouletteCodec.decodeTurnPrompt(r));
        assertEquals(2, RouletteCodec.decodeTurnAction(r));
    }

    @Test void eventsCarryTheirCode() {
        RouletteCodec.encodeCylinderArmed(b, new RouletteCodec.CylinderArmed(2, List.of(0, 1, 3)));
        RouletteCodec.encodePullResult(b, new RouletteCodec.PullResult(2, 3, true, 5, true));
        RouletteCodec.encodeGameOver(b, 1);
        ByteBuffer r = flipped();
        assertEquals(RouletteCodec.EV_CYLINDER_ARMED, r.get() & 0xFF);
        assertEquals(new RouletteCodec.CylinderArmed(2, List.of(0, 1, 3)), RouletteCodec.decodeCylinderArmed(r));
        assertEquals(RouletteCodec.EV_PULL_RESULT, r.get() & 0xFF);
        assertEquals(new RouletteCodec.PullResult(2, 3, true, 5, true), RouletteCodec.decodePullResult(r));
        assertEquals(RouletteCodec.EV_GAME_OVER, r.get() & 0xFF);
        assertEquals(1, RouletteCodec.decodeGameOver(r));
        assertFalse(r.hasRemaining());
    }

    @Test void stateSync() {
        var pulls = List.of(new RouletteCodec.Pull(0, false, 0, false), new RouletteCodec.Pull(1, true, 4, false));
        var s = new RouletteCodec.StateSync(9, filled(32, 5), List.of(0, 1, 2), new int[] {1, 0, 1, 0}, 5, 2, 255, 300, pulls);
        RouletteCodec.encodeStateSync(b, s);
        ByteBuffer r = flipped();
        assertEquals(RouletteCodec.EV_STATE_SYNC, r.get() & 0xFF);
        RouletteCodec.StateSync d = RouletteCodec.decodeStateSync(r);
        assertEquals(9, d.cylinderNo());
        assertArrayEquals(s.commit(), d.commit());
        assertEquals(s.aliveIds(), d.aliveIds());
        assertArrayEquals(s.spinsLeft(), d.spinsLeft());
        assertEquals(5, d.chamber());
        assertEquals(2, d.shotsSinceSpin());
        assertEquals(255, d.actorId());
        assertEquals(300, d.timeoutTicksLeft());
        assertEquals(pulls, d.pulls());
        assertFalse(r.hasRemaining());
    }
}
