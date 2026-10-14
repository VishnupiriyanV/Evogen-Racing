package party.netclient.roulette;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;
import party.common.game.roulette.ShellRng;
import static org.junit.jupiter.api.Assertions.*;

class RouletteVerifierTest {
    private static final int LOAD = 4, MY_SEAT = 1, SEATS = 3;

    private byte[] seed;
    private byte[][] nonces;
    private boolean[] order;
    private int live, total;
    private Map<Integer, List<Integer>> dealt;
    private RouletteVerifier v;

    /** An honest load exactly as the server would play it. */
    @BeforeEach void honestLoad() {
        SecureRandom r = new SecureRandom();
        seed = new byte[32];
        r.nextBytes(seed);
        nonces = new byte[4][16];
        for (byte[] n : nonces) r.nextBytes(n);
        byte[] outcome = RouletteRng.outcome(seed, LOAD, nonces);
        total = ShellRng.shellCount(outcome);
        live = ShellRng.liveCount(outcome, total);
        order = ShellRng.order(outcome, live, total);
        dealt = new TreeMap<>();
        for (int s = 0; s < SEATS; s++) {
            List<Integer> items = new ArrayList<>();
            for (int it : ShellRng.dealtItems(outcome, s)) items.add(it);
            dealt.put(s, items);
        }
        v = new RouletteVerifier();
        v.onCommit(LOAD, RouletteRng.commitOf(seed));
        v.setMyNonce(LOAD, nonces[MY_SEAT]);
    }

    /** Peek at shell 0, eject shell 1 with a beer, fire the rest. */
    private void play(boolean[] seen) {
        v.onLoad(LOAD, live, total - live, dealt);
        v.onShell(LOAD, 0, seen[0], RouletteVerifier.PEEKED);
        v.onShell(LOAD, 0, seen[0], RouletteVerifier.FIRED);
        v.onShell(LOAD, 1, seen[1], RouletteVerifier.EJECTED);
        for (int i = 2; i < total; i++) v.onShell(LOAD, i, seen[i], RouletteVerifier.FIRED);
    }

    private RouletteVerifier.Result reveal(byte[] s, byte[][] n) {
        assertNull(v.markEnded(LOAD), "no verdict before the reveal");
        return v.onReveal(LOAD, s, n, MY_SEAT);
    }

    @Test void honestTranscriptVerifies() {
        play(order);
        RouletteVerifier.Result r = reveal(seed, nonces);
        assertTrue(r.verified(), r.failure());
        assertArrayEquals(order, r.order());
        assertTrue(r.steps().stream().noneMatch(s -> s.contains("FAIL")));
    }

    @Test void revealBeforeTheLastShotWaitsForIt() {
        play(order);
        assertNull(v.onReveal(LOAD, seed, nonces, MY_SEAT), "the load has not ended on screen yet");
        RouletteVerifier.Result r = v.markEnded(LOAD);
        assertTrue(r.verified(), r.failure());
    }

    @Test void flippedSeedIsDetected() {
        play(order);
        byte[] bad = seed.clone();
        bad[0] ^= 1;
        RouletteVerifier.Result r = reveal(bad, nonces);
        assertFalse(r.verified());
        assertEquals("seed does not match commitment", r.failure());
    }

    @Test void replacedNonceIsDetected() {
        play(order);
        byte[][] bad = new byte[4][];
        for (int i = 0; i < 4; i++) bad[i] = nonces[i].clone();
        bad[MY_SEAT][3] ^= 0x40;
        RouletteVerifier.Result r = reveal(seed, bad);
        assertFalse(r.verified());
        assertEquals("my nonce was replaced", r.failure());
    }

    @Test void forgedShotIsDetected() {
        // every shell fired (no peek or beer), the last one reported with the wrong colour
        v.onLoad(LOAD, live, total - live, dealt);
        for (int i = 0; i < total; i++) v.onShell(LOAD, i, i == total - 1 ? !order[i] : order[i], RouletteVerifier.FIRED);
        RouletteVerifier.Result r = reveal(seed, nonces);
        assertFalse(r.verified());
        assertEquals("shot #" + total + " does not match", r.failure());
    }

    @Test void forgedPeekIsDetected() {
        v.onLoad(LOAD, live, total - live, dealt);
        v.onShell(LOAD, 0, !order[0], RouletteVerifier.PEEKED); // the server lied to my magnifier
        v.onShell(LOAD, 0, order[0], RouletteVerifier.FIRED);
        RouletteVerifier.Result r = reveal(seed, nonces);
        assertFalse(r.verified());
        assertEquals("peek does not match", r.failure());
    }

    @Test void forgedBeerIsDetected() {
        v.onLoad(LOAD, live, total - live, dealt);
        v.onShell(LOAD, 0, !order[0], RouletteVerifier.EJECTED);
        RouletteVerifier.Result r = reveal(seed, nonces);
        assertFalse(r.verified());
        assertEquals("ejected shell does not match", r.failure());
    }

    @Test void wrongCountsAreDetected() {
        v.onLoad(LOAD, live + 1, total - live - 1, dealt);
        RouletteVerifier.Result r = reveal(seed, nonces);
        assertFalse(r.verified());
        assertEquals("announced counts do not match", r.failure());
    }

    @Test void riggedItemsAreDetected() {
        Map<Integer, List<Integer>> rigged = new TreeMap<>(dealt);
        List<Integer> mine = new ArrayList<>(dealt.get(0));
        mine.set(0, mine.get(0) % 5 + 1);
        rigged.put(0, mine);
        v.onLoad(LOAD, live, total - live, rigged);
        RouletteVerifier.Result r = reveal(seed, nonces);
        assertFalse(r.verified());
        assertEquals("items dealt to seat 0 do not match", r.failure());
    }

    @Test void reconnectSkipsTheNonceCheck() {
        v = new RouletteVerifier();
        v.loadSync(LOAD, RouletteRng.commitOf(seed), live, total - live,
                List.of(new RouletteCodec.Shell(0, order[0])), List.of(new RouletteCodec.Shell(1, order[1])));
        v.onShell(LOAD, 1, order[1], RouletteVerifier.FIRED);
        RouletteVerifier.Result r = reveal(seed, nonces);
        assertTrue(r.verified(), r.failure());
        assertTrue(r.steps().get(1).contains("skipped"));
    }

    @Test void revealWithoutCommitFails() {
        RouletteVerifier.Result r = new RouletteVerifier().onReveal(9, seed, nonces, 0);
        assertFalse(r.verified());
    }
}
