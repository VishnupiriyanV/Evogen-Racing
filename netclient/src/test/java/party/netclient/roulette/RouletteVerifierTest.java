package party.netclient.roulette;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;
import static org.junit.jupiter.api.Assertions.*;

class RouletteVerifierTest {
    private static final int CYL = 4, MY_SEAT = 1;

    private byte[] seed;
    private byte[][] nonces;
    private RouletteVerifier v;
    private final List<RouletteCodec.Pull> pulls = new ArrayList<>();

    /** Plays an honest cylinder exactly like the server: pull, pull, spin & pull, ... until the bang. */
    @BeforeEach void honestTranscript() {
        SecureRandom r = new SecureRandom();
        seed = new byte[32];
        r.nextBytes(seed);
        nonces = new byte[4][16];
        for (byte[] n : nonces) r.nextBytes(n);
        byte[] outcome = RouletteRng.outcome(seed, CYL, nonces);
        int bullet = RouletteRng.bulletChamber(outcome);
        int chamber = 0, spinIndex = 0, turn = 0;
        while (true) {
            boolean spin = turn == 2;
            if (spin) chamber = RouletteRng.spinChamber(outcome, spinIndex++);
            boolean bang = chamber == bullet;
            pulls.add(new RouletteCodec.Pull(turn % 3, spin, chamber, bang));
            if (bang) break;
            chamber = (chamber + 1) % 6;
            turn++;
        }
        v = new RouletteVerifier();
        v.onCommit(CYL, RouletteRng.commitOf(seed));
        v.setMyNonce(CYL, nonces[MY_SEAT]);
    }

    private RouletteVerifier.Result reveal(byte[] s, byte[][] n) {
        for (RouletteCodec.Pull p : pulls) v.onPull(CYL, p);
        return v.onReveal(CYL, s, n, MY_SEAT);
    }

    @Test void honestTranscriptVerifies() {
        RouletteVerifier.Result r = reveal(seed, nonces);
        assertTrue(r.verified(), r.failure());
    }

    @Test void flippedSeedIsDetected() {
        byte[] bad = seed.clone();
        bad[0] ^= 1;
        RouletteVerifier.Result r = reveal(bad, nonces);
        assertFalse(r.verified());
        assertEquals("seed does not match commitment", r.failure());
    }

    @Test void replacedNonceIsDetected() {
        byte[][] bad = new byte[4][];
        for (int i = 0; i < 4; i++) bad[i] = nonces[i].clone();
        bad[MY_SEAT][3] ^= 0x40;
        RouletteVerifier.Result r = reveal(seed, bad);
        assertFalse(r.verified());
        assertEquals("my nonce was replaced", r.failure());
    }

    @Test void forgedPullIsDetected() {
        RouletteCodec.Pull first = pulls.get(0);
        pulls.set(0, new RouletteCodec.Pull(first.actorId(), first.spun(), (first.chamber() + 1) % 6, first.bang()));
        RouletteVerifier.Result r = reveal(seed, nonces);
        assertFalse(r.verified());
        assertEquals("pull #1 does not match", r.failure());
    }

    @Test void reconnectSkipsTheNonceCheck() {
        v = new RouletteVerifier();
        v.loadSync(CYL, RouletteRng.commitOf(seed), List.of());
        for (RouletteCodec.Pull p : pulls) v.onPull(CYL, p);
        RouletteVerifier.Result r = v.onReveal(CYL, seed, nonces, MY_SEAT);
        assertTrue(r.verified(), r.failure());
    }
}
