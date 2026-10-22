package evogen.common.game.roulette;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Commit-reveal randomness for Russian Roulette. Used by the server to decide, and by every
 * client to VERIFY after the reveal. Pure functions; no state.
 *
 * Protocol (one "cylinder"):
 *  1. server: seed = 32 random bytes (SecureRandom); broadcast COMMIT = SHA-256(seed)
 *  2. each client: on COMMIT, reply NONCE = 16 random bytes (SecureRandom)
 *  3. server: once all nonces are in (or 3 s timeout -> missing nonce = 16 zero bytes):
 *       outcome = SHA-256(seed || cylinderNo(1 byte) || nonce[slot0] || ... || nonce[slot3])
 *     slots are seat indices 0..3; empty seats contribute 16 zero bytes.
 *  4. bullet chamber, first actor and every SPIN result are derived from outcome (below)
 *  5. when the cylinder ends (BANG): broadcast REVEAL = seed + all nonces. Clients check
 *     SHA-256(seed) == COMMIT, recompute everything and compare with what they saw.
 * The commit is published BEFORE the nonces exist, so the server cannot pick a seed that
 * favours an outcome, and no client can predict the outcome because it never sees the seed.
 */
public final class RouletteRng {
    private RouletteRng() {}

    public static final int CHAMBERS = 6;
    public static final int SEED_BYTES = 32;
    public static final int NONCE_BYTES = 16;
    public static final int MAX_SEATS = 4;

    public static byte[] sha256(byte[]... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (byte[] p : parts) md.update(p);
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);   // every JDK ships SHA-256
        }
    }

    public static byte[] commitOf(byte[] seed) { return sha256(seed); }

    public static boolean verifyCommit(byte[] commit, byte[] seed) {
        return MessageDigest.isEqual(commit, sha256(seed));
    }

    /** @param noncesBySeat length MAX_SEATS; null entries count as 16 zero bytes */
    public static byte[] outcome(byte[] seed, int cylinderNo, byte[][] noncesBySeat) {
        byte[][] parts = new byte[2 + MAX_SEATS][];
        parts[0] = seed;
        parts[1] = new byte[]{(byte) cylinderNo};
        for (int i = 0; i < MAX_SEATS; i++) {
            byte[] n = (noncesBySeat != null && i < noncesBySeat.length) ? noncesBySeat[i] : null;
            parts[2 + i] = (n != null) ? n : new byte[NONCE_BYTES];
        }
        return sha256(parts);
    }

    /** Chamber 0..5 that holds the bullet. */
    public static int bulletChamber(byte[] outcome) {
        return uniform(sha256(outcome, new byte[]{'B'}), CHAMBERS);
    }

    /** Index into the list of alive seats (sorted ascending) of who acts first. */
    public static int firstActorIndex(byte[] outcome, int aliveCount) {
        return uniform(sha256(outcome, new byte[]{'F'}), aliveCount);
    }

    /** Chamber the cylinder lands on after the k-th SPIN of this cylinder (k = 0, 1, 2, ...). */
    public static int spinChamber(byte[] outcome, int k) {
        return uniform(sha256(outcome, new byte[]{'S', (byte) k}), CHAMBERS);
    }

    /** Unbiased value in [0, n) using rejection sampling over the hash bytes (avoids modulo bias). */
    static int uniform(byte[] hash, int n) {
        if (n <= 0 || n > 256) throw new IllegalArgumentException("n=" + n);
        int limit = 256 - (256 % n);
        byte[] h = hash;
        while (true) {
            for (byte b : h) {
                int v = b & 0xFF;
                if (v < limit) return v % n;
            }
            h = sha256(h);   // astronomically unlikely
        }
    }
}
